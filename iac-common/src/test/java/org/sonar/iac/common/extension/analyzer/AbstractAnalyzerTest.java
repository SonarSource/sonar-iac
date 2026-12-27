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
package org.sonar.iac.common.extension.analyzer;

import com.sonarsource.scanner.engine.sensor.test.fixtures.SensorContextTester;
import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import org.apache.commons.io.FileUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.event.Level;
import org.sonar.api.batch.fs.InputFile;
import org.sonar.api.config.Configuration;
import org.sonar.api.testfixtures.log.LogTesterJUnit5;
import org.sonar.iac.common.api.tree.Tree;
import org.sonar.iac.common.extension.DurationStatistics;
import org.sonar.iac.common.extension.FailFastException;
import org.sonar.iac.common.extension.IacSensor;
import org.sonar.iac.common.extension.ParseException;
import org.sonar.iac.common.extension.TreeParser;
import org.sonar.iac.common.extension.visitors.InputFileContext;
import org.sonar.iac.common.extension.visitors.SensorTelemetry;
import org.sonar.iac.common.extension.visitors.TreeVisitor;
import org.sonar.iac.common.testing.IacTestUtils;
import org.sonar.scanner.plugin.api.impl.config.MapSettings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

abstract class AbstractAnalyzerTest {

  @TempDir
  protected File tmpDir;
  protected File baseDir;

  protected SensorContextTester context;
  protected TreeParser parser;
  protected DurationStatistics durationStatistics;
  protected SensorTelemetry sensorTelemetry;

  protected InputFile emptyFile;
  protected InputFile fileWithContent;
  protected TreeVisitor<InputFileContext> checksVisitor;

  @RegisterExtension
  public LogTesterJUnit5 logTester = new LogTesterJUnit5().setLevel(Level.DEBUG);

  @BeforeEach
  void init() throws IOException {
    parser = parser();
    durationStatistics = new DurationStatistics(mock(Configuration.class));
    sensorTelemetry = new SensorTelemetry();
    baseDir = tmpDir.toPath().toRealPath().resolve("test-project").toFile();
    FileUtils.forceMkdir(baseDir);
    context = SensorContextTester.create(baseDir);
    emptyFile = IacTestUtils.inputFile("empty.txt", baseDir.toPath(), "  ", null);
    fileWithContent = IacTestUtils.inputFile("file.txt", baseDir.toPath(), "Some content", null);
    checksVisitor = mock(TreeVisitor.class);
  }

  abstract Analyzer analyzer(List<TreeVisitor<InputFileContext>> visitors, TreeVisitor<InputFileContext> checksVisitor);

  @Test
  void shouldParseEmptyFile() {
    Analyzer analyzer = analyzer(Collections.emptyList(), checksVisitor);
    List<InputFile> files = List.of(emptyFile);
    assertThat(analyzer.analyseFiles(context, files, "iac")).isTrue();
  }

  @Test
  void shouldFailWhenCancelled() {
    Analyzer analyzer = analyzer(Collections.emptyList(), checksVisitor);
    List<InputFile> files = List.of(emptyFile);
    context.setCancelled(true);
    assertThat(analyzer.analyseFiles(context, files, "iac")).isFalse();
  }

  @Test
  void shouldReportParsingErrorOnInvalidFile() throws IOException {
    Analyzer analyzer = analyzer(Collections.emptyList(), checksVisitor);
    List<InputFile> files = List.of(IacTestUtils.invalidInputFile());
    assertThat(analyzer.analyseFiles(context, files, "iac")).isTrue();
    assertThat(logTester.logs(Level.WARN)).containsExactly("Cannot read 'InvalidFile'");

    List<String> debugLogs = logTester.logs(Level.DEBUG);
    assertThat(debugLogs).hasSize(2);
    assertThat(debugLogs.get(0)).isEqualTo("Invalid file mock");
    assertThat(debugLogs.get(1)).startsWith("org.sonar.iac.common.extension.ParseException: Cannot read 'InvalidFile'");
  }

  @Test
  void shouldReportOnParseException() {
    when(parser.parse(anyString(), any(InputFileContext.class))).thenThrow(new ParseException("Custom parse exception", null, null));
    Analyzer analyzer = analyzer(Collections.emptyList(), checksVisitor);
    List<InputFile> files = List.of(fileWithContent);
    analyzer.analyseFiles(context, files, "iac");

    assertThat(logTester.logs(Level.WARN)).containsExactly("Custom parse exception");
    List<String> debugLogs = logTester.logs(Level.DEBUG);
    assertThat(debugLogs).hasSize(1);
    assertThat(debugLogs.get(0)).startsWith("org.sonar.iac.common.extension.ParseException: Custom parse exception");
  }

  @Test
  void shouldTrackFilesCountAndParsedOnSuccessInTelemetry() {
    Analyzer analyzer = analyzer(Collections.emptyList(), checksVisitor);

    analyzer.analyseFiles(context, List.of(fileWithContent, fileWithContent), "terraform");

    assertThat(sensorTelemetry.getTelemetry())
      .containsEntry("iac.terraform.files.count", "2")
      .containsEntry("iac.terraform.files.parsed", "2");
  }

  @Test
  void shouldTrackFilesCountAndParsedOnParseFailureInTelemetry() {
    when(parser.parse(anyString(), any(InputFileContext.class))).thenThrow(new ParseException("Parse error", null, null));
    Analyzer analyzer = analyzer(Collections.emptyList(), checksVisitor);

    analyzer.analyseFiles(context, List.of(fileWithContent, fileWithContent), "terraform");

    assertThat(sensorTelemetry.getTelemetry())
      .containsEntry("iac.terraform.files.count", "2")
      .containsEntry("iac.terraform.files.parsed", "0");
  }

  @Test
  void shouldTrackFilesCountAndParsedOnEmptyFileInTelemetry() {
    Analyzer analyzer = analyzer(Collections.emptyList(), checksVisitor);
    analyzer.analyseFiles(context, List.of(emptyFile), "terraform");
    assertThat(sensorTelemetry.getTelemetry())
      .containsEntry("iac.terraform.files.count", "1")
      .containsEntry("iac.terraform.files.parsed", "0");
  }

  @Test
  void shouldCountFileAsParsedEvenWhenVisitorFailsInFailFastMode() {
    TreeVisitor<InputFileContext> visitorFail = mock(TreeVisitor.class);
    doThrow(new RuntimeException("Visitor failed"))
      .when(visitorFail).scan(any(InputFileContext.class), any(Tree.class));
    MapSettings settings = new MapSettings();
    settings.setProperty(IacSensor.FAIL_FAST_PROPERTY_NAME, true);
    context.setSettings(settings);
    Analyzer analyzer = analyzer(List.of(visitorFail), checksVisitor);
    List<InputFile> files = List.of(fileWithContent);

    assertThatThrownBy(() -> analyzer.analyseFiles(context, files, "terraform"))
      .isInstanceOf(IllegalStateException.class);

    assertThat(sensorTelemetry.getTelemetry())
      .containsEntry("iac.terraform.files.parsed", "1");
  }

  @Test
  void shouldReportOnRuntimeException() {
    when(parser.parse(anyString(), any(InputFileContext.class))).thenThrow(new RuntimeException("Custom runtime exception"));
    Analyzer analyzer = analyzer(Collections.emptyList(), checksVisitor);
    List<InputFile> files = List.of(fileWithContent);
    analyzer.analyseFiles(context, files, "iac");

    assertThat(logTester.logs(Level.WARN)).containsExactly("Cannot parse 'file.txt'");
    List<String> debugLogs = logTester.logs(Level.DEBUG);
    assertThat(debugLogs).hasSize(2);
    assertThat(debugLogs.get(0)).isEqualTo("Custom runtime exception");
    assertThat(debugLogs.get(1)).startsWith("org.sonar.iac.common.extension.ParseException: Cannot parse 'file.txt'");
  }

  @Test
  void shouldStopTheAnalysisWhenTheParserThrowsAFailFastException() {
    var failFast = new FailFastException("Failed to convert the embedded script", new IllegalStateException("invalid node"));
    when(parser.parse(anyString(), any(InputFileContext.class))).thenThrow(failFast);

    Analyzer analyzer = analyzer(Collections.emptyList(), checksVisitor);
    List<InputFile> files = List.of(fileWithContent);

    assertThatThrownBy(() -> analyzer.analyseFiles(context, files, "iac")).isSameAs(failFast);
    assertThat(context.allAnalysisErrors()).isEmpty();
  }

  @Test
  void shouldReportErrorOnVisitorScanException() {
    TreeVisitor<InputFileContext> visitorFail = mock(TreeVisitor.class);
    doThrow(new RuntimeException("Exception when scan mock"))
      .when(visitorFail).scan(any(InputFileContext.class), any(Tree.class));
    Analyzer analyzer = analyzer(List.of(visitorFail), checksVisitor);
    List<InputFile> files = List.of(fileWithContent);
    analyzer.analyseFiles(context, files, "iac");

    assertThat(logTester.logs(Level.WARN)).containsExactly("Cannot analyse 'file.txt': Exception when scan mock");
  }

  @Test
  void shouldThrowFailFastExceptionWhenAVisitorFailsAndFailFastIsTrue() {
    TreeVisitor<InputFileContext> visitorFail = mock(TreeVisitor.class);
    doThrow(new RuntimeException("Exception when scan mock"))
      .when(visitorFail).scan(any(InputFileContext.class), any(Tree.class));
    Analyzer analyzer = analyzer(List.of(visitorFail), checksVisitor);
    List<InputFile> files = List.of(fileWithContent);
    MapSettings settings = new MapSettings();
    settings.setProperty(IacSensor.FAIL_FAST_PROPERTY_NAME, true);
    context.setSettings(settings);

    assertThatThrownBy(() -> analyzer.analyseFiles(context, files, "iac"))
      .isInstanceOf(FailFastException.class)
      .hasMessage("Exception when analyzing 'file.txt'");
    assertThat(logTester.logs(Level.WARN)).containsExactly("Cannot analyse 'file.txt': Exception when scan mock");
  }

  @Test
  void shouldStopTheAnalysisWhenAVisitorThrowsAFailFastException() {
    var failFast = new FailFastException("Failed to convert the embedded script", new IllegalStateException("invalid node"));
    TreeVisitor<InputFileContext> visitorFail = mock(TreeVisitor.class);
    doThrow(failFast).when(visitorFail).scan(any(InputFileContext.class), any(Tree.class));
    Analyzer analyzer = analyzer(List.of(visitorFail), checksVisitor);
    List<InputFile> files = List.of(fileWithContent);

    assertThatThrownBy(() -> analyzer.analyseFiles(context, files, "iac")).isSameAs(failFast);
    assertThat(context.allAnalysisErrors()).isEmpty();
    assertThat(logTester.logs(Level.WARN)).isEmpty();
  }

  @Test
  void shouldParseAndVisitWithSuccess() {
    TreeVisitor<InputFileContext> visitor = mock(TreeVisitor.class);
    Analyzer analyzer = analyzer(List.of(visitor), checksVisitor);
    List<InputFile> files = List.of(fileWithContent);

    assertThat(analyzer.analyseFiles(context, files, "iac")).isTrue();
  }

  TreeParser parser() {
    TreeParser treeParser = mock(TreeParser.class);
    Tree tree = mock(Tree.class);
    when(treeParser.parse(anyString(), any(InputFileContext.class))).thenReturn(tree);
    return treeParser;
  }
}
