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
package org.sonar.iac.kubernetes.plugin;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.event.Level;
import org.sonar.api.batch.fs.FileSystem;
import org.sonar.api.batch.fs.InputFile;
import org.sonar.api.batch.sensor.SensorContext;
import org.sonar.api.testfixtures.log.LogTesterJUnit5;
import org.sonar.iac.common.filesystem.FileSystemUtils;
import org.sonar.iac.common.yaml.tree.FileTree;
import org.sonar.iac.helm.ShiftedMarkedYamlEngineException;
import org.sonar.iac.kubernetes.visitors.HelmInputFileContext;
import org.sonar.scanner.plugin.api.impl.fs.predicates.DefaultFilePredicates;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;
import static org.sonar.iac.common.filesystem.FileSystemUtils.retrieveHelmProjectFolder;

class HelmParserTest {
  @RegisterExtension
  public LogTesterJUnit5 logTester = new LogTesterJUnit5().setLevel(Level.DEBUG);
  private final InputFile inputFile = mock(InputFile.class);

  private final SensorContext sensorContext = mock(SensorContext.class);
  private HelmInputFileContext inputFileContext;
  private final FileSystem fileSystem = mock(FileSystem.class);

  @BeforeEach
  void setup() throws URISyntaxException {
    when(sensorContext.fileSystem()).thenReturn(fileSystem);
    when(fileSystem.predicates()).thenReturn(new DefaultFilePredicates(Path.of(".")));
    when(fileSystem.baseDir()).thenReturn(new File("chart/"));
    when(inputFile.filename()).thenReturn("foo.yaml");
    when(inputFile.uri()).thenReturn(new URI("file:///chart/templates/foo.yaml"));
    when(inputFile.toString()).thenReturn("/chart/templates/foo.yaml");

    try (var ignored = mockStatic(FileSystemUtils.class)) {
      when(retrieveHelmProjectFolder(any(), any())).thenReturn(Path.of("/chart"));
      inputFileContext = spy(new HelmInputFileContext(sensorContext, inputFile, null));
    }
  }

  @Test
  void shouldShiftMarkedYamlExceptions() {
    var evaluated = """
      key: | #1
        .
        .
        .
        . #2
      invalid-key #3""";

    assertThatThrownBy(() -> parseTemplate(evaluated))
      .isInstanceOf(ShiftedMarkedYamlEngineException.class);

    assertThat(logTester.logs(Level.DEBUG))
      .contains("Shifting YAML exception from [6:12] to [3:1]");
  }

  @Test
  void shouldRemoveEmptyLinesAfterEvaluation() throws IOException {
    // language=yaml
    String evaluated = """
      apiVersion: apps/v1 #1
      kind: StatefulSet #2
      metadata: #3
        name: helm-chart-sonarqube-dce-search #4
      spec: #5
        livenessProbe: #6
          exec: #7
            command: #8
              - sh #9
              - -c #10
              #14
              - | #15
                bar #16 #17
          initialDelaySeconds: 60 #18
        #19""";

    FileTree file = parseTemplate(evaluated);

    assertThat(file.documents()).hasSize(1);
    assertThat(file.documents().get(0).children()).hasSize(4);
  }

  static Stream<Named<String>> documentSeparatorsAfterEvaluation() {
    return Stream.of(
      Named.of("should not crash on new document after evaluation",
        // language=yaml
        """
          --- #5
          apiVersion: v1 #6
          kind: Pod #7
          metadata: #8
          spec: #9"""),
      Named.of("should remove line number comment for new document at end after evaluation",
        // language=yaml
        """
          apiVersion: v1 #6
          kind: Pod #7
          metadata: #8
          spec: #9
          --- #12"""),
      Named.of("should remove line number comment for end document after evaluation",
        // language=yaml
        """
          apiVersion: v1 #6
          kind: Pod #7
          metadata: #8
          spec: #9
          ... #10"""));
  }

  @ParameterizedTest
  @MethodSource("documentSeparatorsAfterEvaluation")
  void shouldNotCrashAndRemoveLineNumberCommentForNewOrEndDocumentAfterEvaluation(String evaluated) throws IOException {
    FileTree file = parseTemplate(evaluated);

    assertThat(file.documents().get(0).children()).hasSize(4);
  }

  private FileTree parseTemplate(String evaluated) throws IOException {
    var valuesFile = mock(InputFile.class);
    when(valuesFile.filename()).thenReturn("values.yaml");
    when(valuesFile.contents()).thenReturn("foo: bar");
    when(sensorContext.fileSystem().inputFile(any())).thenReturn(valuesFile);

    var processor = new TestHelmProcessor(evaluated);
    var helmParserLocal = new HelmParser(processor);
    return helmParserLocal.parseHelmFile(evaluated, inputFileContext);
  }
}
