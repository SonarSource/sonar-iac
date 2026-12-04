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
	"os"
	"os/exec"
	"path/filepath"
	"testing"

	"github.com/stretchr/testify/assert"
	"github.com/stretchr/testify/require"
)

func TestWindowsLauncher(t *testing.T) {
	dir := t.TempDir()
	launcher, err := os.ReadFile("../make.bat")
	require.NoError(t, err)
	require.NoError(t, os.WriteFile(filepath.Join(dir, "make.bat"), launcher, 0600))

	stubDir := t.TempDir()
	const report = `{"Test":"TestExample"}`
	stub := "@if \"%~1\"==\"test\" echo " + report + "\r\n@exit /b %GO_STUB_EXIT%\r\n"
	require.NoError(t, os.WriteFile(filepath.Join(stubDir, "go.cmd"), []byte(stub), 0600))

	for _, tc := range []struct {
		name       string
		args       []string
		goExit     string
		exitCode   int
		stderrText string
	}{
		{name: "build failure", args: []string{"build"}, goExit: "7", exitCode: 7},
		{name: "test failure", args: []string{"test"}, goExit: "7", exitCode: 7, stderrText: report},
		{name: "test success", args: []string{"test"}, goExit: "0"},
		{name: "unknown command", args: []string{"unknown"}, goExit: "0", exitCode: 1, stderrText: "Unrecognized command"},
		{name: "no arguments", goExit: "0", exitCode: 1, stderrText: "Usage:"},
		{name: "extra argument", args: []string{"build", "windows"}, goExit: "0", exitCode: 1, stderrText: "Usage:"},
	} {
		t.Run(tc.name, func(t *testing.T) {
			cmd := exec.Command("cmd.exe", append([]string{"/d", "/c", "make.bat"}, tc.args...)...)
			cmd.Dir = dir
			cmd.Env = append(os.Environ(), "PATH="+stubDir+string(os.PathListSeparator)+os.Getenv("PATH"), "GO_STUB_EXIT="+tc.goExit)
			var stdout, stderr bytes.Buffer
			cmd.Stdout = &stdout
			cmd.Stderr = &stderr
			err := cmd.Run()
			require.NotNil(t, cmd.ProcessState, "%v", err)
			assert.Equal(t, tc.exitCode, cmd.ProcessState.ExitCode(), "%s", stderr.String())
			assert.Empty(t, stdout.String())
			if tc.stderrText == "" {
				assert.Empty(t, stderr.String())
			} else {
				assert.Contains(t, stderr.String(), tc.stderrText)
			}
		})
	}
}
