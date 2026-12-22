// SonarQube IaC Plugin
// Copyright (C) SonarSource Sàrl
// mailto:info AT sonarsource DOT com
//
// You can redistribute and/or modify this program under the terms of
// the Sonar Source-Available License Version 1, as published by SonarSource Sàrl.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
// See the Sonar Source-Available License for more details.
//
// You should have received a copy of the Sonar Source-Available License
// along with this program; if not, see https://sonarsource.com/license/ssal/

package main

import (
	"fmt"
	"os"
	"strings"
	"sync"

	"github.com/SonarSource/sonar-iac/sonar-helm-for-iac/src/converters"
	pbstructs "github.com/SonarSource/sonar-iac/sonar-helm-for-iac/src/org.sonar.iac.helm"
	"github.com/sonarsource/go/src/text/template"
	"github.com/sonarsource/go/src/text/template/parse"
)

var converter converters.Converter = &converters.DefaultConverter{}
var serializer converters.Serializer = converters.ProtobufSerializer{}
var loggingCollector = converters.NewDefaultLoggingCollector()
var sourceInput = os.Stdin

func main() {
	var resultWritten sync.Once
	// Only the first result is written: the memory guard and run() must never write at the same time.
	write := func(evaluatedTemplate string, ast *pbstructs.Tree, processingError error) {
		resultWritten.Do(func() { writeResult(evaluatedTemplate, ast, processingError) })
	}
	startMemoryGuard(maxMemoryBytes(os.Args[1:]), memoryGuardInterval, func() {
		write("", nil, errMemoryLimitExceeded)
		os.Exit(0)
	})

	run(sourceInput, write)
}

func run(input *os.File, write func(string, *pbstructs.Tree, error)) {
	templateSources, processingError := converters.ReadAndValidateSources(input, &loggingCollector)

	evaluatedTemplate := ""
	var ast *pbstructs.Tree
	if processingError == nil {
		loggingCollector.AppendLog(fmt.Sprintf("Read in total %d files from stdin; evaluating template <%s>\n", templateSources.NumSources(), templateSources.Name))
		evaluationResult := evaluateTemplate(templateSources)
		ast = converter.ConvertTree(templateSources.TemplateFile(), evaluationResult.Ast)
		evaluatedTemplate, processingError = evaluationResult.Template, evaluationResult.Error
	} else {
		fmt.Fprintf(os.Stderr, "Failed to read input: %s\n", processingError.Error())
	}

	if processingError != nil {
		loggingCollector.FlushLogs()
	}

	write(evaluatedTemplate, ast, processingError)
}

// writeResult serializes the result to stdout.
func writeResult(evaluatedTemplate string, ast *pbstructs.Tree, processingError error) {
	result, err := serializer.Serialize(evaluatedTemplate, ast, processingError)
	if err != nil {
		fmt.Fprintf(os.Stderr, "Failed to serialize evaluated template to Protobuf: %s\n", err.Error())
		os.Exit(1)
	}
	_, err = os.Stdout.Write(result)
	if err != nil {
		fmt.Fprintf(os.Stderr, "Failed to write evaluated template to stdout: %s\n", err.Error())
		os.Exit(1)
	}
}

type EvaluationResult struct {
	Template string
	Ast      *parse.Tree
	Error    error
}

func resultWithError(err error) EvaluationResult {
	return EvaluationResult{"", nil, err}
}

func evaluateTemplate(templateSources *converters.TemplateSources) EvaluationResult {
	data, err := converters.PrepareChartValues(templateSources)
	if err != nil {
		return resultWithError(err)
	}

	referenceFiles := templateSources.TemplateFiles(data["Chart"].(converters.Chart)["Name"].(string))
	return evaluateTemplateWithReferences(templateSources.Name, templateSources.TemplateFile(), data, &referenceFiles)
}

// evaluateTemplateWithReferences evaluates a template also evaluating included templates.
// Note: in Helm, similar function accepts templateName and basePath as parameters, but since we are evaluating only single file at a time
// (the file passed from Java code), we don't need to. For the same reason we can assume that template `templateName` will always be subject
// for rendering, e.g. it won't be a partial (name starting with underscore).
func evaluateTemplateWithReferences(templateName string, templateContent string, values map[string]any, referenceFiles *converters.Files) EvaluationResult {
	tmpl := template.New("aggregatingTemplate")
	// Substitute some of the missing values with zero values. Others will be additionally handled after rendering.
	tmpl.Option("missingkey=zero")

	funcMap := *addCustomFunctions(tmpl)
	funcMap["tpl"] = buildTplFunction(templateName, referenceFiles)
	tmpl.Funcs(funcMap)

	_, err := tmpl.New(templateName).Parse(templateContent)
	if err != nil {
		return resultWithError(err)
	}

	err = addTemplatesIfMissing(tmpl, referenceFiles)
	if err != nil {
		return resultWithError(err)
	}

	return executePreparedTemplate(tmpl, templateName, values)
}

func addTemplatesIfMissing(tmpl *template.Template, referenceFiles *converters.Files) error {
	for name, content := range *referenceFiles {
		if tmpl.Lookup(name) == nil {
			_, err := tmpl.New(name).Parse(string(content))
			if err != nil {
				return err
			}
		}
	}
	return nil
}

func executePreparedTemplate(tmpl *template.Template, templateName string, values map[string]any) EvaluationResult {
	buf := boundedBuilder{limit: maxRenderedOutputBytes}
	err := tmpl.ExecuteTemplate(&buf, templateName, values)
	if err != nil {
		return resultWithError(err)
	}
	// Helm allows some unresolvable (i.e. not provided) values, but Go replaces them with token `<no value>`, which Helm then removes.
	result := strings.ReplaceAll(buf.String(), "<no value>", "")
	return EvaluationResult{result, tmpl.Lookup(templateName).Tree, nil}
}

func buildTplFunction(templateName string, referenceFiles *converters.Files) func(templateContent string, values converters.Values) (string, error) {
	return func(templateContent string, values converters.Values) (string, error) {
		evaluationResult := evaluateTemplateWithReferences(templateName, templateContent, values, referenceFiles)
		err := evaluationResult.Error

		if err != nil {
			return "", err
		}
		return evaluationResult.Template, nil
	}
}
