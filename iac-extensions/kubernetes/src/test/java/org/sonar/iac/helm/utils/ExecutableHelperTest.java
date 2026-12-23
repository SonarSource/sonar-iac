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
package org.sonar.iac.helm.utils;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermissions;
import org.apache.commons.io.FileUtils;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.event.Level;
import org.sonar.api.testfixtures.log.LogTesterJUnit5;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExecutableHelperTest {
  @TempDir
  static File tempDir;

  @RegisterExtension
  public LogTesterJUnit5 logTester = new LogTesterJUnit5().setLevel(Level.DEBUG);

  @AfterAll
  static void cleanup() throws IOException {
    // workaround for Windows due to https://github.com/junit-team/junit5/issues/2811
    FileUtils.deleteDirectory(tempDir);
  }

  @Test
  void shouldThrowIfResourceNotFound() {
    assertThatThrownBy(() -> ExecutableHelper.getBytesFromResource("non-existing.file"))
      .isInstanceOf(IllegalStateException.class)
      .hasMessage("non-existing.file binary not found on class path");
  }

  @Test
  void shouldNotUnpackIfAlreadyExists() throws IOException {
    var executable = "sonar-helm-for-iac-" + OperatingSystemUtils.getCurrentPlatformIfSupported().get();
    var dest = new File(tempDir, executable);
    dest.delete();
    assertThat(dest).doesNotExist();

    var binary = ExecutableHelper.extractFromClasspath(tempDir, executable);
    assertThat(binary).isEqualTo(dest.getAbsolutePath());
    assertThat(dest).exists();
    var lastModified = dest.lastModified();

    var binary2 = ExecutableHelper.extractFromClasspath(tempDir, executable);
    assertThat(binary2).isEqualTo(dest.getAbsolutePath());
    assertThat(dest).exists();
    assertThat(dest.lastModified()).isEqualTo(lastModified);
  }

  @Test
  void shouldReturnEmptyArrayOnIoErrorProcessOutput() throws IOException {
    var process = mock(Process.class);
    var is = mock(InputStream.class);
    when(process.getInputStream()).thenReturn(is);
    when(is.readNBytes(anyInt())).thenThrow(new IOException("Mocked IOException"));

    var bytes = ExecutableHelper.readProcessOutput(process);

    Assertions.assertThat(bytes).isEmpty();
  }

  @Test
  void shouldReturnEmptyArrayAndDestroyProcessWhenOutputExceedsLimit() {
    var process = mock(Process.class);
    when(process.getInputStream()).thenReturn(new ByteArrayInputStream(new byte[11]));

    var bytes = ExecutableHelper.readProcessOutput(process, 10);

    assertThat(bytes).isEmpty();
    verify(process).destroy();
  }

  @Test
  void shouldReturnOutputWithinLimit() {
    var process = mock(Process.class);
    when(process.getInputStream()).thenReturn(new ByteArrayInputStream(new byte[10]));

    var bytes = ExecutableHelper.readProcessOutput(process, 10);

    assertThat(bytes).hasSize(10);
    verify(process, never()).destroy();
  }

  @Test
  void shouldReturnNullOnIoErrorForProcessErrorOutput() {
    var process = mock(Process.class);
    var is = mock(InputStream.class);
    when(process.getErrorStream()).thenReturn(is);

    ExecutableHelper.readProcessErrorOutput(process);

    assertThat(logTester.logs()).contains("Error reading process error output for sonar-helm-for-iac");
  }

  @Test
  void shouldFindExecutableOfHostOnClasspath() {
    var executable = "sonar-helm-for-iac-" + OperatingSystemUtils.getCurrentPlatformIfSupported().orElseThrow();

    assertThat(ExecutableHelper.isOnClasspath(executable)).isTrue();
    assertThat(ExecutableHelper.isOnClasspath("sonar-helm-for-iac-unknown-platform")).isFalse();
  }

  @Test
  @DisabledOnOs(value = OS.WINDOWS, disabledReason = "Every file can be executed on Windows")
  void shouldMakeFileExecutable() throws IOException {
    var file = Files.writeString(tempDir.toPath().resolve("not-executable"), "content");
    Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));

    ExecutableHelper.makeExecutable(file);

    assertThat(Files.getPosixFilePermissions(file)).isEqualTo(PosixFilePermissions.fromString("rwxr--r--"));
  }

  @Test
  void shouldReadPluginVersionWrittenByTheBuild() {
    assertThat(ExecutableHelper.pluginVersion()).hasValueSatisfying(version -> assertThat(version).isNotBlank().doesNotContain("$"));
  }

  @Test
  void shouldReadPluginVersion() throws IOException {
    var properties = "# comment\nversion=1.2.3.4567\n";

    assertThat(ExecutableHelper.readPluginVersion(new ByteArrayInputStream(properties.getBytes(StandardCharsets.UTF_8)))).contains("1.2.3.4567");
  }

  @ParameterizedTest
  @ValueSource(strings = {"version=${version}", "version=", "other=1.2.3"})
  void shouldNotReadPluginVersionThatTheBuildDidNotWrite(String properties) throws IOException {
    assertThat(ExecutableHelper.readPluginVersion(new ByteArrayInputStream(properties.getBytes(StandardCharsets.UTF_8)))).isEmpty();
  }

  @Test
  void shouldNotReadPluginVersionWithoutResource() throws IOException {
    assertThat(ExecutableHelper.readPluginVersion(null)).isEmpty();
  }

  @EnabledIfEnvironmentVariable(named = "GO_CROSS_COMPILE", matches = "1")
  @DisabledOnOs(value = OS.WINDOWS, disabledReason = "We don't cross compile in make.bat")
  @ParameterizedTest
  @FieldSource(value = "org.sonar.iac.helm.utils.OperatingSystemUtils#SUPPORTED_PLATFORMS")
  void shouldContainBinaryForAllPlatforms(String platform) throws IOException {
    var executable = "sonar-helm-for-iac-" + platform;
    assertThat(ExecutableHelper.extractFromClasspath(tempDir, executable)).isNotNull();
  }
}
