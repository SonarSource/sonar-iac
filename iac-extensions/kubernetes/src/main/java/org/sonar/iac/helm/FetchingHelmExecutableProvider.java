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
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.sonar.api.batch.sensor.SensorContext;
import org.sonar.api.scanner.Arch;
import org.sonar.api.scanner.HostPlatform;
import org.sonar.api.scanner.Os;
import org.sonar.api.scanner.ResourceFetcher;
import org.sonar.api.scanner.ScannerSide;
import org.sonar.iac.common.warnings.AnalysisWarningsWrapper;
import org.sonar.iac.helm.utils.ExecutableHelper;
import org.sonar.iac.helm.utils.OperatingSystemUtils;

import static org.sonar.iac.helm.HelmEvaluator.HELM_FOR_IAC_EXECUTABLE;

/**
 * Provides the executable of the host, in this order:
 * <ol>
 *   <li>downloaded through {@link ResourceFetcher} from the static resources of the plugin ZIP, as
 *   {@code helm/sonar-helm-for-iac-<version>-<os>-<arch>.tar.gz}: the scanner checks and caches it;</li>
 *   <li>extracted from the plugin JAR, which holds the executables when the plugin is installed as a JAR;</li>
 *   <li>none: Helm files are not evaluated, with an analysis warning.</li>
 * </ol>
 * Only registered from plugin API 14.2, where {@link ResourceFetcher} and {@link HostPlatform} exist. Even there, a scanner
 * may provide no {@link ResourceFetcher}, as the light scanner of SonarQube Advanced Analysis.
 */
@ScannerSide
public class FetchingHelmExecutableProvider implements HelmExecutableProvider {
  private static final Logger LOG = LoggerFactory.getLogger(FetchingHelmExecutableProvider.class);
  static final String PLUGIN_KEY = "iac";

  @Nullable
  private final ResourceFetcher resourceFetcher;
  private final AnalysisWarningsWrapper analysisWarnings;
  @Nullable
  private final String pluginVersion;

  /**
   * Used by the scanners that provide no {@link ResourceFetcher}: the executable can only come from the plugin JAR.
   */
  public FetchingHelmExecutableProvider(AnalysisWarningsWrapper analysisWarnings) {
    this(null, analysisWarnings);
  }

  public FetchingHelmExecutableProvider(@Nullable ResourceFetcher resourceFetcher, AnalysisWarningsWrapper analysisWarnings) {
    this(resourceFetcher, analysisWarnings, ExecutableHelper.pluginVersion().orElse(null));
  }

  FetchingHelmExecutableProvider(@Nullable ResourceFetcher resourceFetcher, AnalysisWarningsWrapper analysisWarnings, @Nullable String pluginVersion) {
    this.resourceFetcher = resourceFetcher;
    this.analysisWarnings = analysisWarnings;
    this.pluginVersion = pluginVersion;
  }

  @Override
  public Optional<String> executable(SensorContext context, File workingDir) throws IOException {
    var platform = platform(context.hostPlatform());
    if (platform.isEmpty()) {
      LOG.debug("{} is not available for the host platform", HELM_FOR_IAC_EXECUTABLE);
      return Optional.empty();
    }
    var executable = fetch(platform.get(), workingDir);
    if (executable.isEmpty()) {
      executable = ClasspathHelmExecutableProvider.extractFromClasspath(platform.get(), workingDir);
    }
    if (executable.isEmpty()) {
      var message = "Helm files are not analyzed: " + HELM_FOR_IAC_EXECUTABLE + " for " + platform.get() + " can neither be downloaded nor "
        + "found in the plugin JAR. See the analysis logs for details.";
      LOG.warn(message);
      analysisWarnings.addWarning(message);
    }
    return executable;
  }

  private Optional<String> fetch(String platform, File workingDir) throws IOException {
    if (resourceFetcher == null) {
      LOG.debug("The scanner does not download the static resources of plugins");
      return Optional.empty();
    }
    if (pluginVersion == null) {
      LOG.debug("The version of the plugin is not known, so {} cannot be downloaded", HELM_FOR_IAC_EXECUTABLE);
      return Optional.empty();
    }
    var resource = resourcePath(pluginVersion, platform);
    Path directory;
    try {
      directory = resourceFetcher.fetchAndExtract(PLUGIN_KEY, resource);
    } catch (IllegalArgumentException e) {
      // A plugin installed as a JAR has no static resources
      LOG.debug("The plugin has no static resource {}: {}", resource, e.getMessage());
      return Optional.empty();
    } catch (RuntimeException e) {
      // ResourceFetcher is a beta API whose implementations report failures differently, e.g. SonarQube Server reports an HTTP 4xx
      // response with a MessageException. No failure to download must fail the analysis.
      logDownloadFailure(resource, e);
      return Optional.empty();
    }
    var binary = directory.resolve(HELM_FOR_IAC_EXECUTABLE + "-" + platform);
    if (!Files.isRegularFile(binary)) {
      LOG.info("{} has no {}", resource, binary.getFileName());
      return Optional.empty();
    }
    LOG.debug("Using {} downloaded from the static resources of the plugin", binary);
    return Optional.of(executableCopyIfNeeded(binary, workingDir));
  }

  /**
   * Logs why {@code resource} cannot be downloaded, before the executable is taken from the plugin JAR.
   */
  protected void logDownloadFailure(String resource, RuntimeException e) {
    LOG.info("Cannot download {}: {}", resource, e.getMessage());
    LOG.debug("Download failure of {}", resource, e);
  }

  /**
   * @return the path of the archive of the executable of {@code platform} in the static resources of the plugin ZIP
   */
  static String resourcePath(String pluginVersion, String platform) {
    return "helm/" + HELM_FOR_IAC_EXECUTABLE + "-" + pluginVersion + "-" + platform + ".tar.gz";
  }

  /**
   * @return the platform of the host, as one of {@link OperatingSystemUtils#SUPPORTED_PLATFORMS}, or empty if it is not supported.
   * When the scanner does not report the platform, or reports one without executable, it is the platform of the JVM, as before plugin
   * API 14.2 and as {@code KubernetesSensor} checks it: on Windows on ARM, an x64 JVM runs the windows-amd64 executable under emulation.
   */
  static Optional<String> platform(HostPlatform hostPlatform) {
    if (hostPlatform.getOs() != Os.UNKNOWN && hostPlatform.getArch() != Arch.UNKNOWN) {
      var reportedPlatform = platformName(hostPlatform);
      if (OperatingSystemUtils.SUPPORTED_PLATFORMS.contains(reportedPlatform)) {
        return Optional.of(reportedPlatform);
      }
      LOG.debug("{} is not available for {}, the platform reported by the scanner, so the platform of the JVM is used",
        HELM_FOR_IAC_EXECUTABLE, reportedPlatform);
    }
    return OperatingSystemUtils.getCurrentPlatformIfSupported();
  }

  private static String platformName(HostPlatform hostPlatform) {
    var os = switch (hostPlatform.getOs()) {
      // Built without cgo, so the Linux executable also runs with the musl C library of Alpine
      case LINUX, ALPINE -> "linux";
      case MACOS -> "darwin";
      case WINDOWS -> "windows";
      default -> hostPlatform.getOs().name();
    };
    var arch = switch (hostPlatform.getArch()) {
      case X64 -> "amd64";
      case AARCH64 -> "arm64";
      default -> hostPlatform.getArch().name();
    };
    return os + "-" + arch;
  }

  /**
   * The downloaded files are read-only and shared with other analyses, so they are never changed: when the archive lost the
   * executable bit, a copy in the working directory is made executable instead.
   */
  static String executableCopyIfNeeded(Path binary, File workingDir) throws IOException {
    if (Files.isExecutable(binary)) {
      return binary.toAbsolutePath().toString();
    }
    var copy = workingDir.toPath().resolve(binary.getFileName().toString());
    Files.copy(binary, copy, StandardCopyOption.REPLACE_EXISTING);
    ExecutableHelper.makeExecutable(copy);
    return copy.toAbsolutePath().toString();
  }
}
