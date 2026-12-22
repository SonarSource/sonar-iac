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
	"encoding/binary"
	"os"
	"os/exec"
	"runtime"
	"testing"
	"time"

	pbstructs "github.com/SonarSource/sonar-iac/sonar-helm-for-iac/src/org.sonar.iac.helm"
	"github.com/stretchr/testify/assert"
	"github.com/stretchr/testify/require"
	"google.golang.org/protobuf/proto"
)

var memoryHolder []byte

func Test_max_memory_bytes_reads_argument(t *testing.T) {
	assert.Equal(t, uint64(256*bytesPerMb), maxMemoryBytes([]string{"--max-memory-mb=256"}))
}

func Test_max_memory_bytes_ignores_unknown_arguments(t *testing.T) {
	assert.Equal(t, uint64(128*bytesPerMb), maxMemoryBytes([]string{"-test.run=Foo", "--max-memory-mb=128"}))
}

func Test_max_memory_bytes_falls_back_to_default(t *testing.T) {
	for _, args := range [][]string{nil, {"--max-memory-mb="}, {"--max-memory-mb=abc"}, {"--max-memory-mb=0"}, {"--max-memory-mb=127"}, {"--max-memory-mb=-5"}} {
		assert.Equal(t, uint64(defaultMaxMemoryMb*bytesPerMb), maxMemoryBytes(args), "args: %v", args)
	}
}

func Test_memory_guard_calls_callback_when_limit_is_exceeded(t *testing.T) {
	exceeded := make(chan struct{}, 1)
	memoryHolder = make([]byte, 64*bytesPerMb)
	touchPages(memoryHolder)
	t.Cleanup(func() { memoryHolder = nil })

	t.Cleanup(startMemoryGuard(32*bytesPerMb, time.Millisecond, func() { exceeded <- struct{}{} }))

	select {
	case <-exceeded:
	case <-time.After(5 * time.Second):
		t.Fatal("memory guard did not report the exceeded limit")
	}
}

func Test_memory_guard_does_not_call_callback_below_limit(t *testing.T) {
	exceeded := make(chan struct{}, 1)

	t.Cleanup(startMemoryGuard(4096*bytesPerMb, time.Millisecond, func() { exceeded <- struct{}{} }))

	select {
	case <-exceeded:
		t.Fatal("memory guard reported an exceeded limit although memory is below it")
	case <-time.After(100 * time.Millisecond):
	}
}

func Test_evaluation_over_memory_limit_returns_error_result(t *testing.T) {
	template := `{{ $x := "a" }}{{ range until 31 }}{{ $x = join "" (list $x $x) }}{{ end }}`

	result := runBinary(t, "128", template)

	assert.Contains(t, result.GetError(), errMemoryLimitExceeded.Error())
}

func Test_evaluation_under_memory_limit_returns_normal_result(t *testing.T) {
	result := runBinary(t, "128", "name: {{ .Chart.Name }}")

	assert.Empty(t, result.GetError())
	assert.Equal(t, "name: test-project", result.GetTemplate())
}

// runBinary runs main() in a subprocess, as the Java side does, and returns the decoded result.
func runBinary(t *testing.T, maxMemoryMb, template string) *pbstructs.TemplateEvaluationResult {
	t.Helper()
	if runtime.GOOS == "windows" {
		t.Skip("skipping test on Windows because it times out")
	}

	if os.Getenv("RUN_HELM_BINARY") == "1" {
		os.Args = []string{"sonar-helm-for-iac", "--max-memory-mb=" + os.Getenv("MAX_MEMORY_MB")}
		main()
		os.Exit(0)
	}

	cmd := exec.Command(os.Args[0], "-test.run="+t.Name()+"$")
	cmd.Env = append(os.Environ(), "RUN_HELM_BINARY=1", "MAX_MEMORY_MB="+maxMemoryMb)
	cmd.Stdin = bytes.NewReader(binaryInput(template))
	output, err := cmd.Output()
	require.NoError(t, err)

	result := &pbstructs.TemplateEvaluationResult{}
	require.NoError(t, proto.Unmarshal(output, result))
	return result
}

func binaryInput(template string) []byte {
	var input bytes.Buffer
	writeFile := func(name, content string) {
		_ = binary.Write(&input, binary.BigEndian, uint32(len(name)))
		input.WriteString(name)
		_ = binary.Write(&input, binary.BigEndian, uint32(len(content)))
		input.WriteString(content)
	}
	writeFile("templates/a.yaml", template)
	_ = binary.Write(&input, binary.BigEndian, uint32(2))
	writeFile("values.yaml", "")
	writeFile("Chart.yaml", string(DefaultChartYaml))
	return input.Bytes()
}

func touchPages(memory []byte) {
	for i := 0; i < len(memory); i += 4096 {
		memory[i] = 1
	}
}
