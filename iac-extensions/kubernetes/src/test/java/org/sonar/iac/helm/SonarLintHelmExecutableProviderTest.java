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

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.slf4j.event.Level;
import org.sonar.api.batch.sensor.SensorContext;
import org.sonar.api.scanner.HostPlatform;
import org.sonar.api.scanner.ResourceFetcher;
import org.sonar.api.testfixtures.log.LogTesterJUnit5;
import org.sonar.iac.helm.utils.ExecutableHelper;
import org.sonar.iac.helm.utils.OperatingSystemUtils;
import org.sonarsource.api.sonarlint.SonarLintSide;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static org.sonar.iac.helm.HelmEvaluator.HELM_FOR_IAC_EXECUTABLE;

class SonarLintHelmExecutableProviderTest {
  private static final String HOST_EXECUTABLE = "sonar-helm-for-iac-" + OperatingSystemUtils.getCurrentPlatformIfSupported().orElseThrow();

  @RegisterExtension
  LogTesterJUnit5 logTester = new LogTesterJUnit5().setLevel(Level.DEBUG);

  @TempDir
  Path tempDir;

  private File workingDir;
  private Path extractedArchiveDir;
  private final ResourceFetcher resourceFetcher = mock(ResourceFetcher.class);
  private final SensorContext context = mock(SensorContext.class);
  private final SonarLintHelmExecutableProvider sonarLintHelmExecutableProvider = new SonarLintHelmExecutableProvider(resourceFetcher);

  @BeforeEach
  void setUp() throws IOException {
    workingDir = Files.createDirectory(tempDir.resolve("work")).toFile();
    extractedArchiveDir = Files.createDirectory(tempDir.resolve("sonarlint-storage"));
    // sonarlint-core before 12.5 does not report the host platform
    when(context.hostPlatform()).thenReturn(HostPlatform.UNKNOWN);
  }

  @Test
  void shouldUseExecutableDownloadedBySonarLint() throws IOException {
    var binary = Files.writeString(extractedArchiveDir.resolve(HOST_EXECUTABLE), "binary");
    ExecutableHelper.makeExecutable(binary);
    when(resourceFetcher.fetchAndExtract(eq("iac"), anyString())).thenReturn(extractedArchiveDir);

    var executable = sonarLintHelmExecutableProvider.executable(context, workingDir);

    assertThat(executable).contains(binary.toAbsolutePath().toString());
    assertThat(workingDir).isEmptyDirectory();
  }

  @Test
  void shouldExtractFromJarWhenSonarLintCannotDownload() throws IOException {
    // Thrown by sonarlint-core in standalone mode while it lists no resource of the plugin
    when(resourceFetcher.fetchAndExtract(anyString(), anyString())).thenThrow(new IllegalStateException("Plugin 'iac' has no bundled hashes for its resources"));

    var executable = sonarLintHelmExecutableProvider.executable(context, workingDir);

    assertThat(executable).contains(new File(workingDir, HOST_EXECUTABLE).getAbsolutePath());
    // Every analysis takes this path while sonarlint-core gets the plugin from a JAR, so it is not logged at INFO level
    assertThat(logTester.logs(Level.INFO)).isEmpty();
    assertThat(logTester.logs(Level.DEBUG)).anyMatch(log -> log.startsWith("Cannot download helm/" + HELM_FOR_IAC_EXECUTABLE + "-")
      && log.endsWith(": Plugin 'iac' has no bundled hashes for its resources"));
  }

  @Test
  void shouldExtractFromJarWhenSonarLintProvidesNoResourceFetcher() throws IOException {
    var providerWithoutResourceFetcher = new SonarLintHelmExecutableProvider();

    var executable = providerWithoutResourceFetcher.executable(context, workingDir);

    assertThat(executable).contains(new File(workingDir, HOST_EXECUTABLE).getAbsolutePath());
    assertThat(logTester.logs(Level.DEBUG)).contains("The scanner does not download the static resources of plugins");
  }

  @Test
  void shouldOnlyLogWhenExecutableCanNeitherBeDownloadedNorFoundInJar() throws IOException {
    when(resourceFetcher.fetchAndExtract(anyString(), anyString())).thenThrow(new IllegalStateException("Plugin 'iac' has no static resource folder"));

    try (var executableHelper = mockStatic(ExecutableHelper.class, Mockito.CALLS_REAL_METHODS)) {
      executableHelper.when(() -> ExecutableHelper.isOnClasspath(HOST_EXECUTABLE)).thenReturn(false);

      var executable = sonarLintHelmExecutableProvider.executable(context, workingDir);

      assertThat(executable).isEmpty();
    }
    assertThat(logTester.logs(Level.WARN)).singleElement().asString().startsWith("Helm files are not analyzed: ");
  }

  @Test
  void shouldLiveAsLongAsTheAnalysisEngineOfSonarLint() {
    var sonarLintSide = SonarLintHelmExecutableProvider.class.getAnnotation(SonarLintSide.class);

    assertThat(sonarLintSide.lifespan()).isEqualTo(SonarLintSide.INSTANCE);
  }
}
