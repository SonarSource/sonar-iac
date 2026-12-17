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
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"github.com/BurntSushi/toml"
	"github.com/Masterminds/sprig/v3"
	"github.com/sonarsource/go/src/text/template"
	"sigs.k8s.io/yaml"
	"slices"
	"strconv"
	"strings"
)

// This is a list of functions that Helm imports from Sprig. It is defined in pkg/engine/funcs.go in Helm and calls sprig.TxtFuncMap(), removing
// only some of the functions (`env`, `expandenv`) and overriding some of the others (`toJson`, `fromJson`, `fail`, `getHostByName`).
var sprigFunctionsWhitelist = []string{
	"abbrev",
	"abbrevboth",
	"add",
	"add1",
	"add1f",
	"addf",
	"adler32sum",
	"ago",
	"all",
	"any",
	"append",
	"atoi",
	"b32dec",
	"b32enc",
	"b64dec",
	"b64enc",
	"base",
	"bcrypt",
	"biggest",
	"buildCustomCert",
	"camelcase",
	"cat",
	"ceil",
	"chunk",
	"clean",
	"coalesce",
	"compact",
	"concat",
	"contains",
	"date",
	"date_in_zone",
	"dateInZone",
	"date_modify",
	"dateModify",
	"decryptAES",
	"deepCopy",
	"deepEqual",
	"default",
	"derivePassword",
	"dict",
	"dig",
	"dir",
	"div",
	"divf",
	"duration",
	"durationRound",
	"empty",
	"encryptAES",
	"ext",
	"fail",
	"first",
	"float64",
	"floor",
	"genCA",
	"genCAWithKey",
	"genPrivateKey",
	"genSelfSignedCert",
	"genSelfSignedCertWithKey",
	"genSignedCert",
	"genSignedCertWithKey",
	"get",
	"has",
	"hasKey",
	"hasPrefix",
	"hasSuffix",
	"hello",
	"htmlDate",
	"htmlDateInZone",
	"htpasswd",
	"indent",
	"initial",
	"initials",
	"int",
	"int64",
	"isAbs",
	"join",
	"kebabcase",
	"keys",
	"kindIs",
	"kindOf",
	"last",
	"list",
	"lower",
	"max",
	"maxf",
	"merge",
	"mergeOverwrite",
	"min",
	"minf",
	"mod",
	"mul",
	"mulf",
	"mustAppend",
	"mustChunk",
	"mustCompact",
	"must_date_modify",
	"mustDateModify",
	"mustDeepCopy",
	"mustFirst",
	"mustFromJson",
	"mustHas",
	"mustInitial",
	"mustLast",
	"mustMerge",
	"mustMergeOverwrite",
	"mustPrepend",
	"mustRegexFind",
	"mustRegexFindAll",
	"mustRegexMatch",
	"mustRegexReplaceAll",
	"mustRegexReplaceAllLiteral",
	"mustRegexSplit",
	"mustRest",
	"mustReverse",
	"mustSlice",
	"mustToDate",
	"mustToJson",
	"mustToPrettyJson",
	"mustToRawJson",
	"mustUniq",
	"mustWithout",
	"nindent",
	"nospace",
	"now",
	"omit",
	"osBase",
	"osClean",
	"osDir",
	"osExt",
	"osIsAbs",
	"pick",
	"pluck",
	"plural",
	"prepend",
	"quote",
	"randAlpha",
	"randAlphaNum",
	"randAscii",
	"randBytes",
	"randInt",
	"randNumeric",
	"regexFind",
	"regexFindAll",
	"regexMatch",
	"regexQuoteMeta",
	"regexReplaceAll",
	"regexReplaceAllLiteral",
	"regexSplit",
	"repeat",
	"replace",
	"rest",
	"reverse",
	"round",
	"semver",
	"semverCompare",
	"seq",
	"set",
	"sha1sum",
	"sha256sum",
	"shuffle",
	"slice",
	"snakecase",
	"sortAlpha",
	"split",
	"splitList",
	"splitn",
	"squote",
	"sub",
	"subf",
	"substr",
	"swapcase",
	"ternary",
	"title",
	"toDate",
	"toDecimal",
	"toPrettyJson",
	"toRawJson",
	"toString",
	"toStrings",
	"trim",
	"trimall",
	"trimAll",
	"trimPrefix",
	"trimSuffix",
	"trunc",
	"tuple",
	"typeIs",
	"typeIsLike",
	"typeOf",
	"uniq",
	"unixEpoch",
	"unset",
	"until",
	"untilStep",
	"untitle",
	"upper",
	"urlJoin",
	"urlParse",
	"uuidv4",
	"values",
	"without",
	"wrap",
	"wrapWith",
}

var sprigFunctions = initSprigFunctions()

var includedNames = make(map[string]int)

const includedMaxRecursion = 1000

const maxRenderedOutputBytes = 64 * 1024 * 1024

// maxSequenceLength bounds the number of elements that until/untilStep/seq are allowed
// to materialize, so a tiny template such as `{{ until 1000000000 }}` cannot force the
// evaluator to allocate a huge slice before anything is ever written out.
const maxSequenceLength = 1 << 20

// maxRandomLength bounds the number of bytes/characters that randBytes/randAlpha/
// randAlphaNum/randAscii/randNumeric are allowed to generate, for the same reason.
const maxRandomLength = 1 << 20

// boundedBuilder is a strings.Builder-backed io.Writer that rejects writes once the
// accumulated output would exceed limit, preventing unbounded memory growth from
// exponentially expanding template output.
type boundedBuilder struct {
	sb    strings.Builder
	limit int
}

var errOutputTooLarge = errors.New("rendered template output exceeds the maximum allowed size")

func (b *boundedBuilder) Write(p []byte) (int, error) {
	if b.sb.Len()+len(p) > b.limit {
		return 0, errOutputTooLarge
	}
	return b.sb.Write(p)
}

func (b *boundedBuilder) String() string {
	return b.sb.String()
}

func initSprigFunctions() template.FuncMap {
	sprigAllFunctions := sprig.TxtFuncMap()

	result := make(template.FuncMap)
	for key, value := range sprigAllFunctions {
		if slices.Contains(sprigFunctionsWhitelist, key) {
			result[key] = value
		}
	}

	// Override functions that can produce arbitrarily large strings with bounded versions, so that the size
	// is checked before (or right after) allocation instead of only when the output is written.
	result["repeat"] = boundedRepeat
	result["indent"] = boundedIndent
	result["nindent"] = boundedNindent
	sprigCat := sprigAllFunctions["cat"].(func(...interface{}) string)
	result["cat"] = func(v ...interface{}) (string, error) {
		return checkResultSize(sprigCat(v...))
	}

	// Override functions that can allocate arbitrarily large slices/strings based solely on
	// an argument value (regardless of whether the result is ever written out), so that the
	// requested size is checked against a strict budget before any memory is reserved.
	result["until"] = boundedUntil
	result["untilStep"] = boundedUntilStep
	result["seq"] = boundedSeq

	sprigRandBytes := sprigAllFunctions["randBytes"].(func(int) (string, error))
	result["randBytes"] = func(count int) (string, error) {
		if count < 0 {
			return "", errors.New("randBytes length must not be negative")
		}
		if count > maxRandomLength {
			return "", errOutputTooLarge
		}
		return sprigRandBytes(count)
	}

	result["randAlpha"] = boundedRandFunc(sprigAllFunctions["randAlpha"].(func(int) string))
	result["randAlphaNum"] = boundedRandFunc(sprigAllFunctions["randAlphaNum"].(func(int) string))
	result["randAscii"] = boundedRandFunc(sprigAllFunctions["randAscii"].(func(int) string))
	result["randNumeric"] = boundedRandFunc(sprigAllFunctions["randNumeric"].(func(int) string))

	return result
}

// boundedRandFunc wraps a Sprig random-string generator (randAlpha, randAlphaNum, randAscii,
// randNumeric), rejecting requests above maxRandomLength before the underlying function gets a
// chance to allocate the buffer. Negative counts are delegated to the original function, which
// mirrors Sprig's own behaviour of returning an empty string.
func boundedRandFunc(fn func(int) string) func(int) (string, error) {
	return func(count int) (string, error) {
		if count > maxRandomLength {
			return "", errOutputTooLarge
		}
		return fn(count), nil
	}
}

// sequenceLength computes, using overflow-safe uint64 arithmetic, how many elements
// untilStep(start, stop, step) would produce according to Sprig's semantics, without ever
// looping. It mirrors the loop conditions in Sprig's untilStep exactly:
//   - if stop < start: step >= 0 yields nothing; otherwise it counts down from start while > stop.
//   - if stop >= start: step <= 0 yields nothing; otherwise it counts up from start while < stop.
func sequenceLength(start, stop, step int) uint64 {
	if stop < start {
		if step >= 0 {
			return 0
		}
		d := uint64(start) - uint64(stop)
		s := uint64(0) - uint64(step) // handles step == math.MinInt safely
		return (d-1)/s + 1
	}
	if step <= 0 {
		return 0
	}
	d := uint64(stop) - uint64(start)
	if d == 0 {
		return 0
	}
	s := uint64(step)
	return (d-1)/s + 1
}

// boundedUntilStep mirrors Sprig's untilStep but first checks the number of elements that would
// be produced against maxSequenceLength, returning an error before allocating anything if the
// request is too large. This also fixes Sprig's own susceptibility to an effectively infinite
// loop when step arithmetic wraps around near math.MinInt/math.MaxInt, since the element count is
// computed directly instead of by repeated addition.
func boundedUntilStep(start, stop, step int) ([]int, error) {
	n := sequenceLength(start, stop, step)
	if n > maxSequenceLength {
		return nil, errOutputTooLarge
	}
	v := make([]int, n)
	for k := uint64(0); k < n; k++ {
		v[k] = start + int(k)*step
	}
	return v, nil
}

// boundedUntil mirrors Sprig's until, delegating to boundedUntilStep with the same step
// computation Sprig uses.
func boundedUntil(count int) ([]int, error) {
	step := 1
	if count < 0 {
		step = -1
	}
	return boundedUntilStep(0, count, step)
}

// intSliceToString renders a []int the same way Sprig's intArrayToString does for seq: a
// space-separated list of decimal values with no surrounding brackets, or an empty string.
func intSliceToString(v []int) string {
	parts := make([]string, len(v))
	for i, x := range v {
		parts[i] = strconv.Itoa(x)
	}
	return strings.Join(parts, " ")
}

// boundedSeq mirrors Sprig's seq function (same argument handling and `end+increment` wraparound
// semantics, so results stay identical to Sprig's for in-range inputs) but goes through
// boundedUntilStep so that the requested sequence length is validated before any slice is
// allocated.
func boundedSeq(params ...int) (string, error) {
	increment := 1
	switch len(params) {
	case 0:
		return "", nil
	case 1:
		start := 1
		end := params[0]
		if end < start {
			increment = -1
		}
		v, err := boundedUntilStep(start, end+increment, increment)
		if err != nil {
			return "", err
		}
		return intSliceToString(v), nil
	case 3:
		start := params[0]
		end := params[2]
		step := params[1]
		if end < start {
			increment = -1
			if step > 0 {
				return "", nil
			}
		}
		v, err := boundedUntilStep(start, end+increment, step)
		if err != nil {
			return "", err
		}
		return intSliceToString(v), nil
	case 2:
		start := params[0]
		end := params[1]
		step := 1
		if end < start {
			step = -1
		}
		v, err := boundedUntilStep(start, end+step, step)
		if err != nil {
			return "", err
		}
		return intSliceToString(v), nil
	default:
		return "", nil
	}
}

func checkResultSize(result string) (string, error) {
	if len(result) > maxRenderedOutputBytes {
		return "", errOutputTooLarge
	}
	return result, nil
}

func boundedRepeat(count int, str string) (string, error) {
	if count < 0 {
		return "", errors.New("repeat count must not be negative")
	}
	if len(str) > 0 && count > maxRenderedOutputBytes/len(str) {
		return "", errOutputTooLarge
	}
	return strings.Repeat(str, count), nil
}

func checkIndentedSize(spaces int, s string, extra int) error {
	if spaces < 0 {
		return errors.New("indentation must not be negative")
	}
	base := len(s) + extra
	if base > maxRenderedOutputBytes {
		return errOutputTooLarge
	}
	lines := strings.Count(s, "\n") + 1
	if spaces > (maxRenderedOutputBytes-base)/lines {
		return errOutputTooLarge
	}
	return nil
}

func indentLines(spaces int, s string) string {
	pad := strings.Repeat(" ", spaces)
	return pad + strings.ReplaceAll(s, "\n", "\n"+pad)
}

func boundedIndent(spaces int, s string) (string, error) {
	if err := checkIndentedSize(spaces, s, 0); err != nil {
		return "", err
	}
	return indentLines(spaces, s), nil
}

func boundedNindent(spaces int, s string) (string, error) {
	if err := checkIndentedSize(spaces, s, 1); err != nil {
		return "", err
	}
	return "\n" + indentLines(spaces, s), nil
}

func addCustomFunctions(tmpl *template.Template) *template.FuncMap {
	functions := sprigFunctions

	functions["lookup"] = func(string, string, string, string) (map[string]interface{}, error) {
		return map[string]interface{}{}, nil
	}

	functions["include"] = func(name string, data interface{}) (string, error) {
		buf := boundedBuilder{limit: maxRenderedOutputBytes}
		v, ok := includedNames[name]
		if ok {
			if v > includedMaxRecursion {
				return "", errors.New("rendering t has too many recursions. Nested reference name: " + name)
			}
			includedNames[name]++
		} else {
			includedNames[name] = 1
		}
		err := tmpl.ExecuteTemplate(&buf, name, data)
		includedNames[name]--
		return buf.String(), err
	}
	functions["required"] = required

	// Override the builtin print functions, so that strings built in pipelines cannot grow unbounded
	functions["print"] = func(args ...interface{}) (string, error) {
		return checkResultSize(fmt.Sprint(args...))
	}
	functions["printf"] = func(format string, args ...interface{}) (string, error) {
		return checkResultSize(fmt.Sprintf(format, args...))
	}
	functions["println"] = func(args ...interface{}) (string, error) {
		return checkResultSize(fmt.Sprintln(args...))
	}

	functions["getHostByName"] = func(name string) string {
		// IP for documentation purpose
		return "192.0.2.0"
	}
	functions["fail"] = emptyText

	functions["toYaml"] = toYaml
	functions["fromYaml"] = fromYaml
	functions["fromYamlArray"] = fromYamlArray
	functions["toJson"] = toJson
	functions["fromJson"] = fromJson
	functions["fromJsonArray"] = fromJsonArray
	functions["toToml"] = toToml

	return &functions
}

func required(warningMessage string, value interface{}) (interface{}, error) {
	if value == nil {
		return nil, errors.New(warningMessage)
	}
	text, ok := value.(string)
	if ok && text == "" {
		return text, errors.New(warningMessage)
	}
	return value, nil
}

func emptyText(_ string) string {
	return ""
}

func toYaml(input interface{}) string {
	text, err := yaml.Marshal(input)
	if err == nil {
		return strings.TrimSuffix(string(text), "\n")
	}
	return ""
}

func fromYaml(input string) map[string]interface{} {
	result := map[string]interface{}{}
	err := yaml.Unmarshal([]byte(input), &result)
	if err != nil {
		result["Error"] = err.Error()
	}
	return result
}

func fromYamlArray(input string) []interface{} {
	result := []interface{}{}
	err := yaml.Unmarshal([]byte(input), &result)
	if err != nil {
		return []interface{}{err.Error()}
	}
	return result
}

func toJson(input interface{}) string {
	text, err := json.Marshal(input)
	if err != nil {
		return ""
	}
	return string(text)
}

func fromJson(input string) map[string]interface{} {
	result := make(map[string]interface{})
	err := json.Unmarshal([]byte(input), &result)
	if err != nil {
		result["Error"] = err.Error()
	}
	return result
}

func fromJsonArray(input string) []interface{} {
	result := []interface{}{}
	err := json.Unmarshal([]byte(input), &result)
	if err != nil {
		return []interface{}{err.Error()}
	}
	return result
}

func toToml(input interface{}) string {
	result := bytes.NewBuffer(nil)
	encoder := toml.NewEncoder(result)
	err := encoder.Encode(input)
	if err != nil {
		return err.Error()
	}
	return result.String()
}
