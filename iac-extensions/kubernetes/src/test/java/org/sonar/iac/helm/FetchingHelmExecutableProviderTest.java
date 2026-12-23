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
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mockito;
import org.slf4j.event.Level;
import org.sonar.api.batch.sensor.SensorContext;
import org.sonar.api.scanner.Arch;
import org.sonar.api.scanner.HostPlatform;
import org.sonar.api.scanner.Os;
import org.sonar.api.scanner.ResourceFetcher;
import org.sonar.api.testfixtures.log.LogTesterJUnit5;
import org.sonar.api.utils.MessageException;
import org.sonar.iac.common.warnings.AnalysisWarningsWrapper;
import org.sonar.iac.helm.utils.ExecutableHelper;
import org.sonar.iac.helm.utils.OperatingSystemUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FetchingHelmExecutableProviderTest {
  private static final String VERSION = "1.2.3.4567";
  private static final String LINUX_ARCHIVE = "helm/sonar-helm-for-iac-1.2.3.4567-linux-amd64.tar.gz";
  private static final HostPlatform LINUX_AMD64 = hostPlatform(Os.LINUX, Arch.X64);

  @RegisterExtension
  LogTesterJUnit5 logTester = new LogTesterJUnit5().setLevel(Level.DEBUG);

  @TempDir
  Path tempDir;

  private File workingDir;
  private Path extractedArchiveDir;
  private final ResourceFetcher resourceFetcher = mock(ResourceFetcher.class);
  private final AnalysisWarningsWrapper analysisWarnings = mock(AnalysisWarningsWrapper.class);
  private final SensorContext context = mock(SensorContext.class);
  private final FetchingHelmExecutableProvider fetchingHelmExecutableProvider = new FetchingHelmExecutableProvider(resourceFetcher,
    analysisWarnings, VERSION);

  @BeforeEach
  void setUp() throws IOException {
    workingDir = Files.createDirectory(tempDir.resolve("work")).toFile();
    extractedArchiveDir = Files.createDirectory(tempDir.resolve("scanner-cache"));
  }

  @Test
  void shouldUseDownloadedExecutableWhenItIsExecutable() throws IOException {
    var binary = writeExtractedBinary("sonar-helm-for-iac-linux-amd64", true);
    when(context.hostPlatform()).thenReturn(LINUX_AMD64);
    when(resourceFetcher.fetchAndExtract("iac", LINUX_ARCHIVE)).thenReturn(extractedArchiveDir);

    var executable = fetchingHelmExecutableProvider.executable(context, workingDir);

    assertThat(executable).contains(binary.toAbsolutePath().toString());
    assertThat(workingDir).isEmptyDirectory();
    assertThat(logTester.logs(Level.DEBUG)).contains("Using " + binary + " downloaded from the static resources of the plugin");
    verifyNoInteractions(analysisWarnings);
  }

  @Test
  @DisabledOnOs(value = OS.WINDOWS, disabledReason = "Every file can be executed on Windows")
  void shouldRunCopyInWorkingDirWhenDownloadedExecutableLostTheExecutableBit() throws IOException {
    var binary = writeExtractedBinary("sonar-helm-for-iac-linux-amd64", false);
    Files.setPosixFilePermissions(binary, PosixFilePermissions.fromString("r--r--r--"));
    when(context.hostPlatform()).thenReturn(LINUX_AMD64);
    when(resourceFetcher.fetchAndExtract("iac", LINUX_ARCHIVE)).thenReturn(extractedArchiveDir);

    var executable = fetchingHelmExecutableProvider.executable(context, workingDir);

    var copy = workingDir.toPath().resolve("sonar-helm-for-iac-linux-amd64");
    assertThat(executable).contains(copy.toAbsolutePath().toString());
    assertThat(copy).isExecutable().hasSameBinaryContentAs(binary);
    // The files of the scanner cache are shared and read-only
    assertThat(Files.getPosixFilePermissions(binary)).isEqualTo(PosixFilePermissions.fromString("r--r--r--"));
  }

  @ParameterizedTest
  @CsvSource({
    "LINUX, X64, linux-amd64",
    "LINUX, AARCH64, linux-arm64",
    "ALPINE, X64, linux-amd64",
    "ALPINE, AARCH64, linux-arm64",
    "MACOS, X64, darwin-amd64",
    "MACOS, AARCH64, darwin-arm64",
    "WINDOWS, X64, windows-amd64"
  })
  void shouldFetchArchiveOfHostPlatform(Os os, Arch arch, String platform) throws IOException {
    var binary = writeExtractedBinary("sonar-helm-for-iac-" + platform, true);
    when(context.hostPlatform()).thenReturn(hostPlatform(os, arch));
    when(resourceFetcher.fetchAndExtract("iac", "helm/sonar-helm-for-iac-1.2.3.4567-" + platform + ".tar.gz")).thenReturn(extractedArchiveDir);

    var executable = fetchingHelmExecutableProvider.executable(context, workingDir);

    assertThat(executable).contains(binary.toAbsolutePath().toString());
  }

  @ParameterizedTest
  @CsvSource({
    "WINDOWS, AARCH64",
    "LINUX, PPC64LE",
    "LINUX, S390X",
    "ZOS, S390X"
  })
  void shouldFetchArchiveOfJvmPlatformWhenHostPlatformHasNoExecutable(Os os, Arch arch) throws IOException {
    // For example an x64 JVM on Windows on ARM, where the windows-amd64 executable runs under emulation
    var binary = writeExtractedBinary("sonar-helm-for-iac-windows-amd64", true);
    when(context.hostPlatform()).thenReturn(hostPlatform(os, arch));
    when(resourceFetcher.fetchAndExtract("iac", "helm/sonar-helm-for-iac-1.2.3.4567-windows-amd64.tar.gz")).thenReturn(extractedArchiveDir);

    try (var operatingSystemUtils = mockStatic(OperatingSystemUtils.class, Mockito.CALLS_REAL_METHODS)) {
      operatingSystemUtils.when(OperatingSystemUtils::getCurrentPlatformIfSupported).thenReturn(Optional.of("windows-amd64"));
      var executable = fetchingHelmExecutableProvider.executable(context, workingDir);

      assertThat(executable).contains(binary.toAbsolutePath().toString());
    }
  }

  @ParameterizedTest
  @CsvSource({
    "WINDOWS, AARCH64",
    "LINUX, PPC64LE",
    "LINUX, S390X",
    "ZOS, S390X"
  })
  void shouldProvideNoExecutableWhenNeitherHostNorJvmPlatformIsSupported(Os os, Arch arch) throws IOException {
    when(context.hostPlatform()).thenReturn(hostPlatform(os, arch));

    try (var operatingSystemUtils = mockStatic(OperatingSystemUtils.class, Mockito.CALLS_REAL_METHODS)) {
      operatingSystemUtils.when(OperatingSystemUtils::getCurrentPlatformIfSupported).thenReturn(Optional.empty());
      var executable = fetchingHelmExecutableProvider.executable(context, workingDir);

      assertThat(executable).isEmpty();
      verifyNoInteractions(resourceFetcher, analysisWarnings);
    }
  }

  @ParameterizedTest
  @MethodSource("unknownHostPlatforms")
  void shouldDetectPlatformFromJvmWhenHostPlatformIsUnknown(HostPlatform hostPlatform) {
    assertThat(FetchingHelmExecutableProvider.platform(hostPlatform)).isEqualTo(OperatingSystemUtils.getCurrentPlatformIfSupported());
  }

  static Stream<HostPlatform> unknownHostPlatforms() {
    return Stream.of(HostPlatform.UNKNOWN, hostPlatform(Os.LINUX, Arch.UNKNOWN), hostPlatform(Os.UNKNOWN, Arch.X64));
  }

  @Test
  void shouldExtractFromJarWhenPluginHasNoStaticResource() throws IOException {
    when(context.hostPlatform()).thenReturn(HostPlatform.UNKNOWN);
    when(resourceFetcher.fetchAndExtract(anyString(), anyString())).thenThrow(new IllegalArgumentException("No resource for plugin iac"));

    var executable = fetchingHelmExecutableProvider.executable(context, workingDir);

    assertThat(executable).contains(hostExecutableInWorkingDir());
    assertThat(logTester.logs(Level.DEBUG)).anyMatch(log -> log.startsWith("The plugin has no static resource helm/sonar-helm-for-iac-1.2.3.4567-")
      && log.endsWith(": No resource for plugin iac"));
    verifyNoInteractions(analysisWarnings);
  }

  @ParameterizedTest
  @MethodSource("downloadFailures")
  void shouldExtractFromJarWhenDownloadFails(RuntimeException failure) throws IOException {
    when(context.hostPlatform()).thenReturn(HostPlatform.UNKNOWN);
    when(resourceFetcher.fetchAndExtract(anyString(), anyString())).thenThrow(failure);

    var executable = fetchingHelmExecutableProvider.executable(context, workingDir);

    assertThat(executable).contains(hostExecutableInWorkingDir());
    assertThat(logTester.logs(Level.INFO)).anyMatch(log -> log.startsWith("Cannot download helm/sonar-helm-for-iac-1.2.3.4567-")
      && log.endsWith(": " + failure.getMessage()));
    verifyNoInteractions(analysisWarnings);
  }

  static Stream<RuntimeException> downloadFailures() {
    return Stream.of(
      new UncheckedIOException(new IOException("Connection refused")),
      new IllegalStateException("Checksum mismatch"),
      MessageException.of("HTTP 403"));
  }

  @Test
  void shouldExtractFromJarWhenArchiveHasNoExecutable() throws IOException {
    writeExtractedBinary("other-file", true);
    when(context.hostPlatform()).thenReturn(HostPlatform.UNKNOWN);
    when(resourceFetcher.fetchAndExtract(anyString(), anyString())).thenReturn(extractedArchiveDir);

    var executable = fetchingHelmExecutableProvider.executable(context, workingDir);

    assertThat(executable).contains(hostExecutableInWorkingDir());
    assertThat(logTester.logs(Level.INFO)).anyMatch(log -> log.startsWith("helm/sonar-helm-for-iac-1.2.3.4567-")
      && log.contains(".tar.gz has no sonar-helm-for-iac-"));
  }

  @Test
  void shouldExtractFromJarWhenScannerProvidesNoResourceFetcher() throws IOException {
    var providerWithoutResourceFetcher = new FetchingHelmExecutableProvider(analysisWarnings);
    when(context.hostPlatform()).thenReturn(HostPlatform.UNKNOWN);

    var executable = providerWithoutResourceFetcher.executable(context, workingDir);

    assertThat(executable).contains(hostExecutableInWorkingDir());
    assertThat(logTester.logs(Level.DEBUG)).contains("The scanner does not download the static resources of plugins");
  }

  @Test
  void shouldExtractFromJarWhenPluginVersionIsUnknown() throws IOException {
    var providerWithoutVersion = new FetchingHelmExecutableProvider(resourceFetcher, analysisWarnings, null);
    when(context.hostPlatform()).thenReturn(HostPlatform.UNKNOWN);

    var executable = providerWithoutVersion.executable(context, workingDir);

    assertThat(executable).contains(hostExecutableInWorkingDir());
    verify(resourceFetcher, never()).fetchAndExtract(anyString(), anyString());
  }

  @Test
  void shouldWarnWhenExecutableCanNeitherBeDownloadedNorFoundInJar() throws IOException {
    when(context.hostPlatform()).thenReturn(LINUX_AMD64);
    when(resourceFetcher.fetchAndExtract(anyString(), anyString())).thenThrow(new UncheckedIOException(new IOException("Connection refused")));

    try (var executableHelper = mockStatic(ExecutableHelper.class, Mockito.CALLS_REAL_METHODS)) {
      executableHelper.when(() -> ExecutableHelper.isOnClasspath("sonar-helm-for-iac-linux-amd64")).thenReturn(false);

      var executable = fetchingHelmExecutableProvider.executable(context, workingDir);

      assertThat(executable).isEmpty();
    }
    var message = "Helm files are not analyzed: sonar-helm-for-iac for linux-amd64 can neither be downloaded nor found in the plugin JAR. "
      + "See the analysis logs for details.";
    assertThat(logTester.logs(Level.WARN)).containsExactly(message);
    verify(analysisWarnings).addWarning(message);
  }

  @Test
  void shouldFetchArchiveNamedAfterPluginVersionWrittenByTheBuild() throws IOException {
    var providerWithPluginVersion = new FetchingHelmExecutableProvider(resourceFetcher, analysisWarnings);
    when(context.hostPlatform()).thenReturn(LINUX_AMD64);
    when(resourceFetcher.fetchAndExtract(anyString(), anyString())).thenThrow(new IllegalArgumentException("No resource"));

    try (var executableHelper = mockStatic(ExecutableHelper.class, Mockito.CALLS_REAL_METHODS)) {
      executableHelper.when(() -> ExecutableHelper.isOnClasspath(anyString())).thenReturn(false);
      providerWithPluginVersion.executable(context, workingDir);
    }

    var pluginVersion = ExecutableHelper.pluginVersion().orElseThrow();
    verify(resourceFetcher).fetchAndExtract("iac", "helm/sonar-helm-for-iac-" + pluginVersion + "-linux-amd64.tar.gz");
  }

  private Path writeExtractedBinary(String name, boolean executable) throws IOException {
    var binary = Files.writeString(extractedArchiveDir.resolve(name), "binary");
    if (executable) {
      ExecutableHelper.makeExecutable(binary);
    }
    return binary;
  }

  private String hostExecutableInWorkingDir() {
    var platform = OperatingSystemUtils.getCurrentPlatformIfSupported().orElseThrow();
    return new File(workingDir, "sonar-helm-for-iac-" + platform).getAbsolutePath();
  }

  private static HostPlatform hostPlatform(Os os, Arch arch) {
    return new HostPlatform() {
      @Override
      public Os getOs() {
        return os;
      }

      @Override
      public Arch getArch() {
        return arch;
      }

      @Override
      public String toString() {
        return os + "-" + arch;
      }
    };
  }
}
