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
	"encoding/base64"
	"fmt"
	"github.com/Masterminds/sprig/v3"
	"github.com/sonarsource/go/src/text/template"
	"github.com/stretchr/testify/assert"
	"math"
	"testing"
	"unsafe"
)

func Test_required(t *testing.T) {
	type args struct {
		warningMessage string
		value          interface{}
	}
	tests := []struct {
		name    string
		args    args
		want    interface{}
		wantErr assert.ErrorAssertionFunc
	}{
		{"value is nil", args{"msg", nil}, nil, assert.Error},
		{"value is not string", args{"msg", 42}, 42, assert.NoError},
		{"value is empty", args{"msg", ""}, "", assert.Error},
		{"value is aaa", args{"msg", "aaa"}, "aaa", assert.NoError},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got, err := required(tt.args.warningMessage, tt.args.value)
			if !tt.wantErr(t, err, fmt.Sprintf("required(%v, %v)", tt.args.warningMessage, tt.args.value)) {
				return
			}
			assert.Equalf(t, tt.want, got, "required(%v, %v)", tt.args.warningMessage, tt.args.value)
		})
	}
}

type ExampleStructure struct {
	A float64
}

func Test_toYamlError(t *testing.T) {

	// NaN cause UnsupportedValueError so actual should be empty string
	input := &ExampleStructure{A: math.NaN()}

	actual := toYaml(input)

	assert.Equal(t, "", actual)
}

func Test_toJsonError(t *testing.T) {
	input := &ExampleStructure{A: math.NaN()}

	actual := toJson(input)

	assert.Equal(t, "", actual)
}

func Test_toTomlError(t *testing.T) {
	type Type struct {
		A unsafe.Pointer
	}
	actual := toToml(&Type{})

	assert.Equal(t, "unsupported type: unsafe.Pointer", actual)
}

func Test_boundedBuilder_rejects_output_over_limit(t *testing.T) {
	b := boundedBuilder{limit: 5}
	_, err := b.Write([]byte("abcde"))
	assert.NoError(t, err)
	_, err = b.Write([]byte("f"))
	assert.Error(t, err)
	assert.Equal(t, "abcde", b.String())
}

func Test_repeat_with_huge_count_fails(t *testing.T) {
	repeatFn := sprigFunctions["repeat"].(func(int, string) (string, error))

	actual, err := repeatFn(2000000000, "a")

	assert.ErrorContains(t, err, "rendered template output exceeds the maximum allowed size")
	assert.Equal(t, "", actual)
}

func Test_repeat_with_negative_count_fails(t *testing.T) {
	repeatFn := sprigFunctions["repeat"].(func(int, string) (string, error))

	actual, err := repeatFn(-1, "a")

	assert.ErrorContains(t, err, "repeat count must not be negative")
	assert.Equal(t, "", actual)
}

func Test_repeat_within_limit(t *testing.T) {
	repeatFn := sprigFunctions["repeat"].(func(int, string) (string, error))

	actual, err := repeatFn(3, "ab")

	assert.NoError(t, err)
	assert.Equal(t, "ababab", actual)
}

func Test_doubling_via_print_fails(t *testing.T) {
	tmpl := template.New("test")
	tmpl.Funcs(*addCustomFunctions(tmpl))
	_, err := tmpl.New("doubling").Parse(`{{ $x := "a" }}{{ range until 40 }}{{ $x = print $x $x }}{{ end }}{{ $x }}`)
	assert.NoError(t, err)

	buf := boundedBuilder{limit: maxRenderedOutputBytes}
	err = tmpl.ExecuteTemplate(&buf, "doubling", nil)

	assert.ErrorContains(t, err, "rendered template output exceeds the maximum allowed size")
}

func Test_indent_with_huge_spaces_fails(t *testing.T) {
	tmpl := template.New("test")
	tmpl.Funcs(*addCustomFunctions(tmpl))
	_, err := tmpl.New("indenting").Parse(`{{ indent 2000000000 "a\nb" }}`)
	assert.NoError(t, err)

	buf := boundedBuilder{limit: maxRenderedOutputBytes}
	err = tmpl.ExecuteTemplate(&buf, "indenting", nil)

	assert.ErrorContains(t, err, "rendered template output exceeds the maximum allowed size")
}

func Test_indent_and_nindent_within_limit(t *testing.T) {
	indentFn := sprigFunctions["indent"].(func(int, string) (string, error))
	nindentFn := sprigFunctions["nindent"].(func(int, string) (string, error))

	indented, err := indentFn(2, "a\nb")
	assert.NoError(t, err)
	assert.Equal(t, "  a\n  b", indented)

	nindented, err := nindentFn(2, "a\nb")
	assert.NoError(t, err)
	assert.Equal(t, "\n  a\n  b", nindented)
}

func Test_include_deep_recursion(t *testing.T) {
	tmpl := template.New("test")
	funcMap := *addCustomFunctions(tmpl)
	tmpl.Funcs(funcMap)
	_, err := tmpl.New("self-referencing").Parse(`{{ include "self-referencing" . }}`)
	assert.NoError(t, err)
	includeFn := funcMap["include"].(func(string, interface{}) (string, error))

	_, err = includeFn("self-referencing", nil)

	assert.ErrorContains(t, err, "rendering t has too many recursions. Nested reference name: self-referencing")
}

// --- until / untilStep / seq: huge or pathological inputs must fail fast, without allocating ---

func Test_until_with_huge_count_fails_via_template(t *testing.T) {
	tmpl := template.New("test")
	tmpl.Funcs(*addCustomFunctions(tmpl))
	_, err := tmpl.New("huge-until").Parse(`{{ $x := until 1000000000 }}done`)
	assert.NoError(t, err)

	buf := boundedBuilder{limit: maxRenderedOutputBytes}
	err = tmpl.ExecuteTemplate(&buf, "huge-until", nil)

	assert.ErrorContains(t, err, "rendered template output exceeds the maximum allowed size")
}

func Test_until_with_huge_negative_count_fails_via_template(t *testing.T) {
	tmpl := template.New("test")
	tmpl.Funcs(*addCustomFunctions(tmpl))
	_, err := tmpl.New("huge-until-negative").Parse(`{{ $x := until -1000000000 }}done`)
	assert.NoError(t, err)

	buf := boundedBuilder{limit: maxRenderedOutputBytes}
	err = tmpl.ExecuteTemplate(&buf, "huge-until-negative", nil)

	assert.ErrorContains(t, err, "rendered template output exceeds the maximum allowed size")
}

func Test_untilStep_with_huge_range_fails_via_template(t *testing.T) {
	tmpl := template.New("test")
	tmpl.Funcs(*addCustomFunctions(tmpl))
	_, err := tmpl.New("huge-untilStep").Parse(`{{ $x := untilStep 0 1000000000 1 }}done`)
	assert.NoError(t, err)

	buf := boundedBuilder{limit: maxRenderedOutputBytes}
	err = tmpl.ExecuteTemplate(&buf, "huge-untilStep", nil)

	assert.ErrorContains(t, err, "rendered template output exceeds the maximum allowed size")
}

func Test_seq_with_huge_single_arg_fails_via_template(t *testing.T) {
	tmpl := template.New("test")
	tmpl.Funcs(*addCustomFunctions(tmpl))
	_, err := tmpl.New("huge-seq-1").Parse(`{{ seq 1000000000 }}`)
	assert.NoError(t, err)

	buf := boundedBuilder{limit: maxRenderedOutputBytes}
	err = tmpl.ExecuteTemplate(&buf, "huge-seq-1", nil)

	assert.ErrorContains(t, err, "rendered template output exceeds the maximum allowed size")
}

func Test_seq_with_huge_two_args_fails_via_template(t *testing.T) {
	tmpl := template.New("test")
	tmpl.Funcs(*addCustomFunctions(tmpl))
	_, err := tmpl.New("huge-seq-2").Parse(`{{ seq 0 1000000000 }}`)
	assert.NoError(t, err)

	buf := boundedBuilder{limit: maxRenderedOutputBytes}
	err = tmpl.ExecuteTemplate(&buf, "huge-seq-2", nil)

	assert.ErrorContains(t, err, "rendered template output exceeds the maximum allowed size")
}

func Test_seq_with_huge_three_args_fails_via_template(t *testing.T) {
	tmpl := template.New("test")
	tmpl.Funcs(*addCustomFunctions(tmpl))
	_, err := tmpl.New("huge-seq-3").Parse(`{{ seq 0 1 1000000000 }}`)
	assert.NoError(t, err)

	buf := boundedBuilder{limit: maxRenderedOutputBytes}
	err = tmpl.ExecuteTemplate(&buf, "huge-seq-3", nil)

	assert.ErrorContains(t, err, "rendered template output exceeds the maximum allowed size")
}

// --- unsafe step math: these must not hang and must produce correct, bounded results ---

func Test_untilStep_large_step_is_fast_and_correct(t *testing.T) {
	untilStepFn := sprigFunctions["untilStep"].(func(int, int, int) ([]int, error))

	got, err := untilStepFn(0, math.MaxInt, math.MaxInt/2+1)

	assert.NoError(t, err)
	assert.Equal(t, []int{0, math.MaxInt/2 + 1}, got)
}

func Test_untilStep_minint_to_maxint_step_one_fails(t *testing.T) {
	untilStepFn := sprigFunctions["untilStep"].(func(int, int, int) ([]int, error))

	got, err := untilStepFn(math.MinInt, math.MaxInt, 1)

	assert.ErrorContains(t, err, "rendered template output exceeds the maximum allowed size")
	assert.Nil(t, got)
}

func Test_untilStep_from_maxint_down_with_minint_step_is_fast_and_correct(t *testing.T) {
	untilStepFn := sprigFunctions["untilStep"].(func(int, int, int) ([]int, error))

	// start=MaxInt, stop=MinInt, step=MinInt (a negative step whose magnitude cannot be
	// represented as a positive int -- must not overflow/wrap when computing the count).
	// i0 = MaxInt (> MinInt, kept); i1 = MaxInt + MinInt = -1 (> MinInt, kept);
	// i2 = -1 + MinInt = MinInt-1, which is not > MinInt, so the sequence stops.
	got, err := untilStepFn(math.MaxInt, math.MinInt, math.MinInt)

	assert.NoError(t, err)
	assert.Equal(t, []int{math.MaxInt, -1}, got)
}

func Test_untilStep_step_near_maxint_from_minint_is_fast(t *testing.T) {
	untilStepFn := sprigFunctions["untilStep"].(func(int, int, int) ([]int, error))

	got, err := untilStepFn(math.MinInt, math.MinInt+3, math.MaxInt)

	assert.NoError(t, err)
	assert.Equal(t, []int{math.MinInt}, got)
}

func Test_seq_single_arg_maxint_is_fast(t *testing.T) {
	seqFn := sprigFunctions["seq"].(func(...int) (string, error))

	// seq(MaxInt) computes untilStep(1, MaxInt+1, 1); MaxInt+1 wraps around to MinInt in Go's
	// int arithmetic (this is Sprig's own `end+increment` expression, preserved verbatim for
	// compatibility), so the resulting call is untilStep(1, MinInt, 1), which yields an empty
	// sequence because MinInt < 1 and step >= 0. The important property under test is that
	// this resolves immediately rather than hanging or allocating a huge slice.
	got, err := seqFn(math.MaxInt)

	assert.NoError(t, err)
	assert.Equal(t, "", got)
}

// --- stop == start edge case: must yield an empty (non-nil) slice, matching Sprig, instead of
// underflowing the overflow-safe uint64 element-count computation ---

func Test_until_zero_matches_sprig_empty_slice(t *testing.T) {
	untilFn := sprigFunctions["until"].(func(int) ([]int, error))
	sprigUntil := sprig.TxtFuncMap()["until"].(func(int) []int)

	got, err := untilFn(0)

	assert.NoError(t, err)
	assert.Equal(t, sprigUntil(0), got)
	assert.Equal(t, []int{}, got)
	assert.NotNil(t, got)
}

func Test_untilStep_stop_equals_start_matches_sprig_empty_slice(t *testing.T) {
	untilStepFn := sprigFunctions["untilStep"].(func(int, int, int) ([]int, error))
	sprigUntilStep := sprig.TxtFuncMap()["untilStep"].(func(int, int, int) []int)

	type args struct{ start, stop, step int }
	cases := []args{
		{5, 5, 1},
		{5, 5, -1},
		{0, 0, 1},
		{0, 0, -1},
		{0, 0, math.MaxInt},
		{0, 0, math.MinInt},
	}
	for _, c := range cases {
		got, err := untilStepFn(c.start, c.stop, c.step)
		assert.NoError(t, err, "untilStep(%d, %d, %d)", c.start, c.stop, c.step)

		want := sprigUntilStep(c.start, c.stop, c.step)
		assert.Equal(t, want, got, "untilStep(%d, %d, %d)", c.start, c.stop, c.step)
		assert.Equal(t, []int{}, got, "untilStep(%d, %d, %d)", c.start, c.stop, c.step)
	}
}

func Test_untilStep_zero_zero_maxint_does_not_overflow_to_huge_result(t *testing.T) {
	// Regression test for sequenceLength's stop>=start branch: when stop == start, d == 0,
	// and the old `(d-1)/s + 1` expression underflowed `d-1` to math.MaxUint64 before dividing,
	// producing a small-but-nonzero, incorrect element count (e.g. 3 for step == math.MaxInt)
	// instead of the empty slice Sprig itself returns for an empty range.
	untilStepFn := sprigFunctions["untilStep"].(func(int, int, int) ([]int, error))

	got, err := untilStepFn(0, 0, math.MaxInt)

	assert.NoError(t, err)
	assert.Equal(t, []int{}, got)
}

func Test_seq_zero_matches_sprig(t *testing.T) {
	seqFn := sprigFunctions["seq"].(func(...int) (string, error))
	sprigSeq := sprig.TxtFuncMap()["seq"].(func(...int) string)

	// seq(0) computes untilStep(1, 0+(-1), -1) = untilStep(1, -1, -1), which is a non-empty,
	// descending sequence ("1 0") according to Sprig -- it does not hit the stop==start case,
	// but it is included here alongside the other zero-related edge cases for completeness.
	got, err := seqFn(0)

	assert.NoError(t, err)
	assert.Equal(t, sprigSeq(0), got)
	assert.Equal(t, "1 0", got)
}

func Test_until_range_over_zero_renders_empty_string(t *testing.T) {
	tmpl := template.New("test")
	tmpl.Funcs(*addCustomFunctions(tmpl))
	_, err := tmpl.New("until-zero").Parse(`{{ range until 0 }}x{{ end }}`)
	assert.NoError(t, err)

	buf := boundedBuilder{limit: maxRenderedOutputBytes}
	err = tmpl.ExecuteTemplate(&buf, "until-zero", nil)

	assert.NoError(t, err)
	assert.Equal(t, "", buf.String())
}

// --- randBytes / rand*: huge or negative requests must fail before allocating ---

func Test_randBytes_with_huge_count_fails(t *testing.T) {
	randBytesFn := sprigFunctions["randBytes"].(func(int) (string, error))

	actual, err := randBytesFn(1 << 30)

	assert.ErrorContains(t, err, "rendered template output exceeds the maximum allowed size")
	assert.Equal(t, "", actual)
}

func Test_randBytes_with_negative_count_fails(t *testing.T) {
	randBytesFn := sprigFunctions["randBytes"].(func(int) (string, error))

	actual, err := randBytesFn(-1)

	assert.ErrorContains(t, err, "randBytes length must not be negative")
	assert.Equal(t, "", actual)
}

func Test_randBytes_within_limit_decodes_to_requested_length(t *testing.T) {
	randBytesFn := sprigFunctions["randBytes"].(func(int) (string, error))

	actual, err := randBytesFn(16)

	assert.NoError(t, err)
	decoded, decodeErr := base64.StdEncoding.DecodeString(actual)
	assert.NoError(t, decodeErr)
	assert.Equal(t, 16, len(decoded))
}

func Test_randAlpha_with_huge_count_fails(t *testing.T) {
	randAlphaFn := sprigFunctions["randAlpha"].(func(int) (string, error))

	actual, err := randAlphaFn(1 << 30)

	assert.ErrorContains(t, err, "rendered template output exceeds the maximum allowed size")
	assert.Equal(t, "", actual)
}

func Test_randAlphaNum_with_huge_count_fails(t *testing.T) {
	fn := sprigFunctions["randAlphaNum"].(func(int) (string, error))

	actual, err := fn(1 << 30)

	assert.ErrorContains(t, err, "rendered template output exceeds the maximum allowed size")
	assert.Equal(t, "", actual)
}

func Test_randAscii_with_huge_count_fails(t *testing.T) {
	fn := sprigFunctions["randAscii"].(func(int) (string, error))

	actual, err := fn(1 << 30)

	assert.ErrorContains(t, err, "rendered template output exceeds the maximum allowed size")
	assert.Equal(t, "", actual)
}

func Test_randNumeric_with_huge_count_fails(t *testing.T) {
	fn := sprigFunctions["randNumeric"].(func(int) (string, error))

	actual, err := fn(1 << 30)

	assert.ErrorContains(t, err, "rendered template output exceeds the maximum allowed size")
	assert.Equal(t, "", actual)
}

func Test_randAlpha_within_limit_has_requested_length(t *testing.T) {
	fn := sprigFunctions["randAlpha"].(func(int) (string, error))

	actual, err := fn(12)

	assert.NoError(t, err)
	assert.Equal(t, 12, len(actual))
}

func Test_rand_functions_with_negative_count_delegate_to_sprig(t *testing.T) {
	randAlphaFn := sprigFunctions["randAlpha"].(func(int) (string, error))
	randAlphaNumFn := sprigFunctions["randAlphaNum"].(func(int) (string, error))
	randAsciiFn := sprigFunctions["randAscii"].(func(int) (string, error))
	randNumericFn := sprigFunctions["randNumeric"].(func(int) (string, error))

	actual, err := randAlphaFn(-1)
	assert.NoError(t, err)
	assert.Equal(t, "", actual)

	actual, err = randAlphaNumFn(-1)
	assert.NoError(t, err)
	assert.Equal(t, "", actual)

	actual, err = randAsciiFn(-1)
	assert.NoError(t, err)
	assert.Equal(t, "", actual)

	actual, err = randNumericFn(-1)
	assert.NoError(t, err)
	assert.Equal(t, "", actual)
}

// --- equivalence with the original Sprig implementations for small, in-range inputs ---

func Test_until_matches_sprig_for_small_inputs(t *testing.T) {
	untilFn := sprigFunctions["until"].(func(int) ([]int, error))
	sprigUntil := sprig.TxtFuncMap()["until"].(func(int) []int)

	for _, count := range []int{0, 1, 5, -1, -5} {
		got, err := untilFn(count)
		assert.NoError(t, err)
		assert.Equal(t, sprigUntil(count), got, "until(%d)", count)
	}
}

func Test_untilStep_matches_sprig_for_small_inputs(t *testing.T) {
	untilStepFn := sprigFunctions["untilStep"].(func(int, int, int) ([]int, error))
	sprigUntilStep := sprig.TxtFuncMap()["untilStep"].(func(int, int, int) []int)

	type args struct{ start, stop, step int }
	cases := []args{
		{0, 10, 1},
		{0, 10, 2},
		{10, 0, -1},
		{10, 0, 1},          // step wrong sign for direction -> empty
		{0, 10, -1},         // step wrong sign for direction -> empty
		{0, 10, 0},          // zero step -> empty
		{5, 5, 1},           // stop == start -> empty
		{5, 5, -1},          // stop == start, negative step -> empty
		{0, 0, 1},           // stop == start at zero -> empty
		{0, 0, -1},          // stop == start at zero, negative step -> empty
		{0, 0, math.MaxInt}, // stop == start, huge step -> empty, must not overflow
		{0, 0, math.MinInt}, // stop == start, huge negative step -> empty, must not overflow
		{-5, 5, 1},
		{5, -5, -1},
	}
	for _, c := range cases {
		got, err := untilStepFn(c.start, c.stop, c.step)
		assert.NoError(t, err)
		assert.Equal(t, sprigUntilStep(c.start, c.stop, c.step), got, "untilStep(%d, %d, %d)", c.start, c.stop, c.step)
	}
}

func Test_seq_matches_sprig_for_small_inputs(t *testing.T) {
	seqFn := sprigFunctions["seq"].(func(...int) (string, error))
	sprigSeq := sprig.TxtFuncMap()["seq"].(func(...int) string)

	cases := [][]int{
		{},
		{5},
		{-5},
		{0}, // start==stop+increment case: seq(0) -> untilStep(1, -1, -1) -> "1 0"
		{1, 5},
		{5, 1},
		{0, 10, 2},
		{10, 0, -2},
		{0, 10, -1}, // end >= start but step negative -> ""
		{1, 2, 3, 4},
	}
	for _, params := range cases {
		got, err := seqFn(params...)
		assert.NoError(t, err)
		assert.Equal(t, sprigSeq(params...), got, "seq(%v)", params)
	}
}
