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

import com.sonarsource.scanner.engine.sensor.test.fixtures.SensorContextTester;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.event.Level;
import org.sonar.api.batch.fs.FileSystem;
import org.sonar.api.batch.fs.InputFile;
import org.sonar.api.batch.sensor.SensorContext;
import org.sonar.api.testfixtures.log.LogTesterJUnit5;
import org.sonar.iac.common.extension.BasicTextPointer;
import org.sonar.iac.common.extension.ParseException;
import org.sonar.iac.common.filesystem.FileSystemUtils;
import org.sonar.iac.common.testing.IacTestUtils;
import org.sonar.iac.helm.HelmEvaluationAbortedException;
import org.sonar.iac.helm.HelmEvaluator;
import org.sonar.iac.helm.HelmEvaluatorMock;
import org.sonar.iac.helm.HelmFileSystem;
import org.sonar.iac.helm.protobuf.TemplateEvaluationResult;
import org.sonar.iac.kubernetes.plugin.filesystem.DefaultFileSystemProvider;
import org.sonar.iac.kubernetes.visitors.HelmInputFileContext;
import org.sonar.scanner.plugin.api.impl.config.MapSettings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.anyMap;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.sonar.iac.common.filesystem.FileSystemUtils.retrieveHelmProjectFolder;

class HelmProcessorTest {
  private final HelmEvaluator helmEvaluator = mock(HelmEvaluator.class);

  @TempDir
  static Path tempDir;
  private final InputFile defaultInputFile = IacTestUtils.inputFile("helm/templates/pod.yaml", tempDir, "", "kubernetes");
  private HelmInputFileContext defaultInputFileContext;

  @RegisterExtension
  public LogTesterJUnit5 logTester = new LogTesterJUnit5().setLevel(Level.DEBUG);

  @BeforeEach
  void setUp() {
    try (var ignored = mockStatic(FileSystemUtils.class)) {
      when(retrieveHelmProjectFolder(any(), any())).thenReturn(tempDir);
      defaultInputFileContext = new HelmInputFileContext(sensorContextWithConfig(new MapSettings()), defaultInputFile, null);
    }
  }

  // -------------------------------------------------
  // ----------Test HelmProcessor.process-------------
  // -------------------------------------------------

  @Test
  void shouldReturnEmptyStringWhenSourceContentIsEmpty() throws IOException {
    var helmProcessor = getHelmProcessor();
    var inputFileContext = mockInputFileContext("chart/templates/foo.yaml", "");
    var processedSource = helmProcessor.process("", inputFileContext);
    assertThat(processedSource).isEmpty();
  }

  // -------------------------------------------------
  // ----Test HelmProcessor.processHelmTemplate-------
  // -------------------------------------------------

  @Test
  void shouldHandleInitializationError() throws IOException {
    doThrow(new IOException("Failed to initialize Helm evaluator")).when(helmEvaluator).initialize(any());
    var helmProcessor = getHelmProcessor();

    assertThat(logTester.logs(Level.DEBUG))
      .contains("Failed to initialize Helm evaluator, analysis of Helm files will be disabled");

    assertThatThrownBy(() -> helmProcessor.processHelmTemplate("foo", mock(HelmInputFileContext.class)))
      .isInstanceOf(IllegalStateException.class)
      .hasMessage("Attempt to process Helm template with uninitialized Helm evaluator");
  }

  @Test
  void shouldRaiseExceptionIfEvaluatorIsNotInitialized() throws IOException {
    var uninitializedHelmEvaluator = mock(HelmEvaluator.class);
    doThrow(new IOException()).when(uninitializedHelmEvaluator).initialize(any());
    var helmProcessor = new HelmProcessor(uninitializedHelmEvaluator, mock(HelmFileSystem.class), mock(KubernetesParserStatistics.class));
    helmProcessor.initialize(mock(SensorContext.class));

    assertThatThrownBy(() -> helmProcessor.processHelmTemplate("foo", null))
      .isInstanceOf(IllegalStateException.class)
      .hasMessage("Attempt to process Helm template with uninitialized Helm evaluator");

    assertThat(logTester.logs(Level.DEBUG)).contains("Failed to initialize Helm evaluator, analysis of Helm files will be disabled");
  }

  @Test
  void shouldNotEvaluateIfSourceIsEmpty() throws IOException {
    var helmProcessor = getHelmProcessor();
    var inputFileContext = mockInputFileContext("chart/templates/foo.yaml", "");

    String evaluatedSource = helmProcessor.processHelmTemplate("", inputFileContext);

    assertThat(evaluatedSource).isNull();
    assertThat(logTester.logs(Level.DEBUG)).contains("The file chart/templates/foo.yaml is blank, skipping evaluation");
  }

  @Test
  void shouldReturnProcessedHelmTemplate() throws IOException {
    var baseDir = Path.of("src/test/resources/helm").toAbsolutePath();
    var inputFile = IacTestUtils.inputFile("templates/nested/double-nested/pod.yaml", baseDir);
    var valuesFile = IacTestUtils.inputFile("values.yaml", baseDir);

    var context = SensorContextTester.create(baseDir);
    context.fileSystem().add(valuesFile);

    HelmFileSystem helmFileSystem = new HelmFileSystem(new DefaultFileSystemProvider(context.fileSystem()));

    var processedFile = IacTestUtils.inputFile("templates/pod.yaml", baseDir);

    var helmEvaluatorMock = HelmEvaluatorMock.builder()
      .setResultTemplate(processedFile.contents())
      .build();

    var fileContext = new HelmInputFileContext(context, inputFile, null);
    var processor = new HelmProcessor(helmEvaluatorMock, helmFileSystem, mock(KubernetesParserStatistics.class));
    processor.initialize(mock(SensorContext.class));

    var result = processor.processHelmTemplate(inputFile.contents(), fileContext);

    assertEquals(result, processedFile.contents());
  }

  @Test
  void validateAndReadFilesShouldThrowExceptionIfMainFileNameContainsLineBreak() {
    var inputFile = mock(InputFile.class);
    when(inputFile.filename()).thenReturn("file\n.yaml");
    when(inputFile.uri()).thenReturn(URI.create("file:/file.yaml"));
    when(inputFile.toString()).thenReturn("file\n.yaml");
    var inputFileContext = spy(new HelmInputFileContext(SensorContextTester.create(tempDir), inputFile, null));
    when(inputFileContext.getHelmProjectDirectory()).thenReturn(Path.of("."));

    var helmProcessor = new HelmProcessor(helmEvaluator, mock(HelmFileSystem.class), mock(KubernetesParserStatistics.class));
    helmProcessor.initialize(mock(SensorContext.class));

    assertThatThrownBy(() -> helmProcessor.processHelmTemplate("{{ }}", inputFileContext))
      .isInstanceOf(ParseException.class)
      .hasMessage("Failed to evaluate Helm file file\n.yaml: File name contains line break");
  }

  @Test
  void shouldThrowExceptionWhenHelpProjectDirectoryIsNull() {
    var inputFile = mock(InputFile.class);
    when(inputFile.filename()).thenReturn("file.yaml");
    when(inputFile.uri()).thenReturn(URI.create("file:/file.yaml"));
    when(inputFile.toString()).thenReturn("file.yaml");
    var inputFileContext = new HelmInputFileContext(SensorContextTester.create(tempDir), inputFile, null);

    var helmProcessor = new HelmProcessor(helmEvaluator, mock(HelmFileSystem.class), mock(KubernetesParserStatistics.class));
    helmProcessor.initialize(mock(SensorContext.class));

    assertThatThrownBy(() -> helmProcessor.processHelmTemplate("{{ }}", inputFileContext))
      .isInstanceOf(ParseException.class)
      .hasMessage("Failed to evaluate Helm file file.yaml: Failed to resolve Helm project directory");
  }

  // -------------------------------------------------
  // -------Test HelmProcessor.evaluateTemplate-------
  // -------------------------------------------------

  @Test
  void evaluateHelmTemplateShouldNotThrowParseException() throws IOException {
    var helmProcessor = getHelmProcessor();
    var templateEvaluationResult = mock(TemplateEvaluationResult.class);
    String path = "path";
    String content = "content";
    Map<String, String> templateDependencies = new HashMap<>();

    var inputFileContext = mockInputFileContext("chart/templates/foo.yaml", content);
    when(helmEvaluator.evaluateTemplate(any(), any(), anyMap(), anyInt())).thenReturn(templateEvaluationResult);

    assertDoesNotThrow(() -> {
      helmProcessor.evaluateHelmTemplate(path, inputFileContext, content, templateDependencies);
    });
  }

  @Test
  void evaluateHelmTemplateShouldPassConfiguredMaxMemoryToEvaluator() throws IOException {
    var helmProcessor = getHelmProcessor();
    var settings = new MapSettings().setProperty(KubernetesSettings.HELM_MAX_MEMORY_KEY, "512");
    var inputFileContext = mockInputFileContext("chart/templates/foo.yaml", "content", settings);
    var templateEvaluationResult = mock(TemplateEvaluationResult.class);
    when(helmEvaluator.evaluateTemplate(any(), any(), anyMap(), anyInt())).thenReturn(templateEvaluationResult);

    helmProcessor.evaluateHelmTemplate("path", inputFileContext, "content", new HashMap<>());

    verify(helmEvaluator).evaluateTemplate("path", "content", Map.of(), 512);
  }

  @Test
  void evaluateHelmTemplateShouldPassDefaultMaxMemoryToEvaluatorWhenNotConfigured() throws IOException {
    var helmProcessor = getHelmProcessor();
    var templateEvaluationResult = mock(TemplateEvaluationResult.class);
    when(helmEvaluator.evaluateTemplate(any(), any(), anyMap(), anyInt())).thenReturn(templateEvaluationResult);

    helmProcessor.evaluateHelmTemplate("path", defaultInputFileContext, "content", new HashMap<>());

    verify(helmEvaluator).evaluateTemplate("path", "content", Map.of(), KubernetesSettings.HELM_MAX_MEMORY_DEFAULT_MB);
  }

  @ParameterizedTest
  @MethodSource("exceptionProvider")
  void evaluateHelmTemplateShouldThrowParseException(Exception exception) throws IOException {
    var helmProcessor = getHelmProcessor();
    String path = "path";
    String content = "content";
    Map<String, String> templateDependencies = new HashMap<>();
    when(helmEvaluator.evaluateTemplate(any(), any(), anyMap(), anyInt())).thenThrow(exception);

    assertThatThrownBy(() -> helmProcessor.evaluateHelmTemplate(path, defaultInputFileContext, content, templateDependencies))
      .isInstanceOf(ParseException.class)
      .hasMessage("Failed to evaluate Helm file helm/templates/pod.yaml: Template evaluation failed");
  }

  @Test
  void evaluateHelmTemplateShouldSkipTheFileWhenTheEvaluationWasAborted() throws IOException {
    var helmProcessor = getHelmProcessor();
    Map<String, String> templateDependencies = new HashMap<>();
    when(helmEvaluator.evaluateTemplate(any(), any(), anyMap(), anyInt()))
      .thenThrow(new HelmEvaluationAbortedException("sonar-helm-for-iac evaluation was aborted: the analyzer is shutting down"));

    var evaluatedTemplate = helmProcessor.evaluateHelmTemplate("path", defaultInputFileContext, "content", templateDependencies);

    // A shutdown is not a problem with the file, so it must not be reported as a failure to evaluate the template
    assertThat(evaluatedTemplate).isNull();
    assertThat(logTester.logs(Level.DEBUG))
      .contains("Evaluation of Helm file helm/templates/pod.yaml was aborted because the analyzer is shutting down, skipping it");
  }

  // -------------------------------------------------
  // ---------------Test Helper methods---------------
  // -------------------------------------------------

  private static Stream<Exception> exceptionProvider() {
    return Stream.of(
      new IllegalStateException("Failed to evaluate template"),
      new IOException("Failed to evaluate template"));
  }

  private HelmProcessor getHelmProcessor() {
    SensorContext sensorContext = mock(SensorContext.class);
    FileSystem fileSystem = mock(FileSystem.class);
    when(sensorContext.fileSystem()).thenReturn(fileSystem);

    var processor = new HelmProcessor(helmEvaluator, mock(HelmFileSystem.class), mock(KubernetesParserStatistics.class));
    processor.initialize(mock(SensorContext.class));

    return processor;
  }

  private static SensorContext sensorContextWithConfig(MapSettings settings) {
    var sensorContext = mock(SensorContext.class);
    when(sensorContext.config()).thenReturn(settings.asConfig());
    return sensorContext;
  }

  private static HelmInputFileContext mockInputFileContext(String filename, String content) throws IOException {
    return mockInputFileContext(filename, content, new MapSettings());
  }

  private static HelmInputFileContext mockInputFileContext(String filename, String content, MapSettings settings) throws IOException {
    var inputFile = mockInputFile(filename, content);
    try (var ignored = mockStatic(FileSystemUtils.class)) {
      when(retrieveHelmProjectFolder(any(), any())).thenReturn(Path.of("/chart"));
      return new HelmInputFileContext(sensorContextWithConfig(settings), inputFile, null);
    }
  }

  private static InputFile mockInputFile(String filename, String content) throws IOException {
    var inputFile = mock(InputFile.class);
    when(inputFile.newPointer(anyInt(), anyInt())).thenReturn(new BasicTextPointer(0, 0));
    when(inputFile.uri()).thenReturn(URI.create("file:/" + filename));
    when(inputFile.toString()).thenReturn(filename);
    when(inputFile.contents()).thenReturn(content);
    return inputFile;
  }
}
