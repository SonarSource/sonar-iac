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
package org.sonar.iac.common.yaml;

import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.sonar.iac.common.api.tree.impl.TextRanges;
import org.sonar.iac.common.yaml.tree.MappingTree;
import org.sonar.iac.common.yaml.tree.ScalarTree;

import static org.assertj.core.api.Assertions.assertThat;

class YamlScalarSourceTest {
  @Test
  void shouldMapLongWhitespaceRunsWithoutOverflow() {
    var source = "command: curl" + " ".repeat(50_000) + "--insecure\n";
    var tree = (MappingTree) new YamlParser().parse(source, null).documents().get(0);
    var text = new YamlScalarSource(source).scalar((ScalarTree) tree.elements().get(0).value());

    assertThat(text).isNotNull();
    int start = text.value().indexOf("--insecure");
    assertThat(text.ranges().get(start).start().lineOffset()).isEqualTo(source.indexOf("--insecure"));
  }

  @ParameterizedTest
  @MethodSource
  void shouldDecodeYamlAndKeepCommandRanges(String scalar, String value, String originalToken) {
    var source = "# 😀 Unicode before the scalar\ncommand: " + scalar + "\n";
    var tree = (MappingTree) new YamlParser().parse(source, null).documents().get(0);
    var command = (ScalarTree) tree.elements().get(0).value();
    var text = new YamlScalarSource(source).scalar(command);

    assertThat(text).isNotNull();
    assertThat(text.value()).isEqualTo(value);
    int start = value.indexOf("--insecure");
    var range = TextRanges.merge(text.ranges().subList(start, start + "--insecure".length()));
    var lines = source.split("\r\n|\r|\n", -1);
    assertThat(range.start().line()).isEqualTo(range.end().line());
    assertThat(lines[range.start().line() - 1].substring(range.start().lineOffset(), range.end().lineOffset())).isEqualTo(originalToken);
  }

  static Stream<Arguments> shouldDecodeYamlAndKeepCommandRanges() {
    return Stream.of(
      Arguments.of("curl --insecure", "curl --insecure", "--insecure"),
      Arguments.of("'curl --insecure'", "curl --insecure", "--insecure"),
      Arguments.of("\"curl \\u002d-insecure\"", "curl --insecure", "\\u002d-insecure"),
      Arguments.of("'echo ''😀''; curl --insecure'", "echo '😀'; curl --insecure", "--insecure"),
      Arguments.of("|\n  echo 😀\n  curl --insecure", "echo 😀\ncurl --insecure\n", "--insecure"),
      Arguments.of(">-\n  curl\n  --insecure", "curl --insecure", "--insecure"),
      Arguments.of("&command 'curl --insecure'", "curl --insecure", "--insecure"),
      Arguments.of("!!str 'curl --insecure'", "curl --insecure", "--insecure"),
      Arguments.of("\"curl\\t--insecure\"", "curl\t--insecure", "--insecure"),
      Arguments.of("\"echo ready\\ncurl --insecure\"", "echo ready\ncurl --insecure", "--insecure"),
      Arguments.of("\"echo \\\"ready\\\"; curl --insecure\"", "echo \"ready\"; curl --insecure", "--insecure"),
      Arguments.of("\"echo C:\\\\tmp; curl --insecure\"", "echo C:\\tmp; curl --insecure", "--insecure"),
      Arguments.of("\"curl \\x2d-insecure\"", "curl --insecure", "\\x2d-insecure"),
      Arguments.of("\"echo \\U0001F600; curl --insecure\"", "echo 😀; curl --insecure", "--insecure"),
      Arguments.of("\"curl \\\n  --insecure\"", "curl --insecure", "--insecure"),
      Arguments.of("\"curl \\\r\n  --insecure\"", "curl --insecure", "--insecure"),
      Arguments.of("|\r\n  echo 😀\r\n  curl --insecure", "echo 😀\ncurl --insecure\n", "--insecure"),
      Arguments.of("|\r  echo 😀\r  curl --insecure", "echo 😀\ncurl --insecure\n", "--insecure"),
      Arguments.of(">-\r  curl\r  --insecure", "curl --insecure", "--insecure"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"|", "|-", ">", "| # no content"})
  void shouldDecodeABlockScalarWithoutContentAtTheEndOfTheFile(String header) {
    var source = "command: " + header;
    var tree = (MappingTree) new YamlParser().parse(source, null).documents().get(0);
    var scalar = (ScalarTree) tree.elements().get(0).value();

    var decoded = new YamlScalarSource(source).scalar(scalar);

    assertThat(decoded).isNotNull();
    assertThat(decoded.value()).isEmpty();
    assertThat(decoded.ranges()).isEmpty();
    assertThat(decoded.origin()).isEqualTo(scalar.textRange());
  }

  @ParameterizedTest
  @ValueSource(strings = {"\"\"", "''"})
  void shouldRetainTheOriginOfAnEmptyScalar(String value) {
    var source = "value: " + value;
    var tree = (MappingTree) new YamlParser().parse(source, null).documents().get(0);
    var scalar = (ScalarTree) tree.elements().get(0).value();

    var decoded = new YamlScalarSource(source).scalar(scalar);

    assertThat(decoded).isNotNull();
    assertThat(decoded.value()).isEmpty();
    assertThat(decoded.ranges()).isEmpty();
    assertThat(decoded.origin()).isEqualTo(scalar.textRange());
  }

  @Test
  void shouldLocateScalarsAfterSupplementaryCharactersOnTheSameLine() {
    var source = "{😀: 1, command: \"curl \\u002d-insecure\"}";
    var tree = (MappingTree) new YamlParser().parse(source, null).documents().get(0);
    var text = new YamlScalarSource(source).scalar((ScalarTree) tree.elements().get(1).value());

    assertThat(text).isNotNull();
    assertThat(text.value()).isEqualTo("curl --insecure");
    int start = text.value().indexOf("--insecure");
    var range = TextRanges.merge(text.ranges().subList(start, start + "--insecure".length()));
    assertThat(source.substring(range.start().lineOffset(), range.end().lineOffset())).isEqualTo("\\u002d-insecure");
  }

  @ParameterizedTest
  @ValueSource(strings = {"0", "a", "b", "t", "\t", "n", "v", "f", "r", "e", "N", "_", "\"", "\\", "/", " "})
  void shouldMapEverySingleCharacterEscapeToItsTwoSourceCharacters(String escape) {
    var source = "value: \"x\\" + escape + "y\"";
    var tree = (MappingTree) new YamlParser().parse(source, null).documents().get(0);
    var scalar = (ScalarTree) tree.elements().get(0).value();

    var decoded = new YamlScalarSource(source).scalar(scalar);

    assertThat(decoded).isNotNull();
    assertThat(decoded.value()).isEqualTo(scalar.value()).hasSize(3);
    assertThat(decoded.ranges().get(1)).isEqualTo(TextRanges.range(1, 9, 1, 11));
  }

}
