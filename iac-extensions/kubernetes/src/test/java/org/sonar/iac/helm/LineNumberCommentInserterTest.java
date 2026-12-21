/*
 * SonarQube IaC Plugin
 * Copyright (C) SonarSource Sàrl
 * mailto:info AT sonarsource DOT com
 *
 * You can redistribute and/or modify this program under the terms of
 * the Sonar Source-Available License Version 1, as published by SonarSource Sàrl.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the Sonar Source-Available License for more details.
 *
 * You should have received a copy of the Sonar Source-Available License
 * along with this program; if not, see https://sonarsource.com/license/ssal/
 */
package org.sonar.iac.helm;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class LineNumberCommentInserterTest {

  @Test
  void shouldAddCommentLineNumberForActualChart() {
    String code = """
        apiVersion: v1
        kind: Pod
        metadata:
          name: example
        {{ if .Values.service.annotations}}
          annotations:
            {{- range $key, $value := .Values.service.annotations }}
            {{ $key }}: {{ $value | quote }}
            {{- end }}
        {{- end }}
        spec:
          containers:
            - name: web
              image: nginx
              ports:
                - name: web
                  containerPort: 80
                  protocol: TCP
              securityContext:
                allowPrivilegeEscalation: true # comment""";
    String expected = """
        apiVersion: v1 #1
        kind: Pod #2
        metadata: #3
          name: example #4
        {{ if .Values.service.annotations}} #5
          annotations: #6
            {{- range $key, $value := .Values.service.annotations }} #7
            {{ $key }}: {{ $value | quote }} #8
            {{- end }} #9
        {{- end }} #10
        spec: #11
          containers: #12
            - name: web #13
              image: nginx #14
              ports: #15
                - name: web #16
                  containerPort: 80 #17
                  protocol: TCP #18
              securityContext: #19
                allowPrivilegeEscalation: true # comment #20""";
    checkHelmProcessing(code, expected);
  }

  @Test
  void shouldAddCommentLineNumber() {
    checkHelmProcessing(
      code("line1",
        "line2",
        "line3"),
      code("line1 #1",
        "line2 #2",
        "line3 #3"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"\n", "\r", "\r\n", "\u2028", "\u2029"})
  void shouldKeepProperCarriageReturn(String carriageReturn) {
    checkHelmProcessing(
      codeSpecific(carriageReturn,
        "line1",
        "",
        "",
        "line4"),
      codeSpecific(carriageReturn,
        "line1 #1",
        " #2",
        " #3",
        "line4 #4"));
  }

  @Test
  void shouldAddCommentLineNumberOnSingleLine() {
    checkHelmProcessing("line1", "line1 #1");
  }

  @Test
  void shouldAddCommentLineNumberOnEmptyFile() {
    checkHelmProcessing("", " #1");
  }

  @Test
  void shouldAddCommentLineNumberOnEmptyLine() {
    checkHelmProcessing(
      code("line1",
        "",
        "line3"),
      code("line1 #1",
        " #2",
        "line3 #3"));
  }

  @Test
  void shouldAddCommentLineNumberOnAlreadyCommentedLine() {
    checkHelmProcessing("line1 # some comment", "line1 # some comment #1");
  }

  @Test
  void shouldAddCommentLineRangeForMultilineTemplates() {
    checkHelmProcessing(
      code("data:",
        "cfg: |-",
        "{{- if or",
        "(eq \"abc\" .Values.foo)",
        "(eq \"def\" .Values.bar)",
        "}}",
        "if",
        "{{- else }}",
        "else",
        "{{- end }}"),
      code("data: #1",
        "cfg: |- #2",
        "{{- if or",
        "(eq \"abc\" .Values.foo)",
        "(eq \"def\" .Values.bar)",
        "}} #3:6",
        "if #7",
        "{{- else }} #8",
        "else #9",
        "{{- end }} #10"));
  }

  @Test
  void shouldNotAddCommentLineNumberWithConsecutiveGoTemplates() {
    checkHelmProcessing(
      code(
        "{{- /*",
        "comment1",
        "*/}} {{- /*",
        "comment2",
        "*/}}"),
      code(
        "{{- /*",
        "comment1",
        "*/}} {{- /*",
        "comment2",
        "*/}} #1:5"));
  }

  @Test
  void shouldNotAddCommentLineNumberWithThreeConsecutiveGoTemplates() {
    checkHelmProcessing(
      code(
        "{{- /* comment1",
        "*/}} {{- /* comment2 */}} {{- /* comment3",
        "*/}}"),
      code(
        "{{- /* comment1",
        "*/}} {{- /* comment2 */}} {{- /* comment3",
        "*/}} #1:3"));
  }

  /**
   * When `{{ end }} is misplaced, there will be no trailing line number comment on each loop iteration. I.e., this example will produce something like
   * (not every line will have `#2` as it should have)
   * <p/>
   * |#1
   * |  foo: bar #1
   * |  bar: foo #2
   */
  @Test
  void shouldAddCommentLineRangesWithLoops() {
    checkHelmProcessing(
      code(
        "{{- range $key, $value := .Values.annotations }}",
        "  {{ $key }}: {{ $value | quote }} {{- end }}{{- end }}"),
      code(
        "{{- range $key, $value := .Values.annotations }} #1",
        "  {{ $key }}: {{ $value | quote }} {{- end }}{{- end }} #2"));
  }

  @Test
  void shouldCalculateUnmatchedBraces() {
    Assertions.assertThat(LineNumberCommentInserter.getNumberOfUnmatchedDoubleOpeningBraces("{{")).isEqualTo(1);
    Assertions.assertThat(LineNumberCommentInserter.getNumberOfUnmatchedDoubleOpeningBraces("{{{{")).isEqualTo(2);
    Assertions.assertThat(LineNumberCommentInserter.getNumberOfUnmatchedDoubleOpeningBraces("{{{{}}")).isEqualTo(1);
    Assertions.assertThat(LineNumberCommentInserter.getNumberOfUnmatchedDoubleOpeningBraces("{{{{}}}}")).isZero();
    Assertions.assertThat(LineNumberCommentInserter.getNumberOfUnmatchedDoubleOpeningBraces("{{{{}}}}}}")).isEqualTo(-1);
  }

  void checkHelmProcessing(String source, String expect) {
    assertThat(LineNumberCommentInserter.addLineComments(source)).isEqualTo(expect);
  }

  String codeSpecific(String carriageReturn, String... lines) {
    return String.join(carriageReturn, lines);
  }

  String code(String... lines) {
    return codeSpecific("\n", lines);
  }
}
