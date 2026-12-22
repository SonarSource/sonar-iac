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
	"errors"
	"runtime/debug"
	"runtime/metrics"
	"strconv"
	"strings"
	"time"
)

const (
	defaultMaxMemoryMb      = 4096
	minMaxMemoryMb          = 128
	maxMemoryArgumentPrefix = "--max-memory-mb="
	memoryGuardInterval     = 10 * time.Millisecond
	bytesPerMb              = 1024 * 1024
)

var errMemoryLimitExceeded = errors.New("template evaluation exceeds the maximum allowed memory")

// maxMemoryBytes reads the `--max-memory-mb=N` argument and falls back to the default for a missing or invalid value.
// Unknown arguments are ignored, so the binary also works when started by `go test`.
func maxMemoryBytes(args []string) uint64 {
	for _, arg := range args {
		if value, found := strings.CutPrefix(arg, maxMemoryArgumentPrefix); found {
			if megabytes, err := strconv.ParseUint(value, 10, 32); err == nil && megabytes >= minMaxMemoryMb {
				return megabytes * bytesPerMb
			}
		}
	}
	return defaultMaxMemoryMb * bytesPerMb
}

// startMemoryGuard calls onExceeded once when the memory held by the Go runtime goes over limitBytes.
// Every Helm evaluation runs in its own process, so this bounds the memory of one evaluation whatever function causes it.
// The returned function stops the guard and restores the previous soft limit.
func startMemoryGuard(limitBytes uint64, interval time.Duration, onExceeded func()) (stop func()) {
	// Soft limit: the GC works harder before the hard limit is reached, so garbage alone does not stop the evaluation
	previousLimit := debug.SetMemoryLimit(int64(limitBytes / 10 * 8))
	done := make(chan struct{})
	samples := []metrics.Sample{
		{Name: "/memory/classes/total:bytes"},
		{Name: "/memory/classes/heap/released:bytes"},
	}
	go func() {
		ticker := time.NewTicker(interval)
		defer ticker.Stop()
		for {
			select {
			case <-done:
				return
			case <-ticker.C:
				metrics.Read(samples)
				if samples[0].Value.Uint64()-samples[1].Value.Uint64() > limitBytes {
					onExceeded()
					return
				}
			}
		}
	}()
	return func() {
		close(done)
		debug.SetMemoryLimit(previousLimit)
	}
}
