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
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.sonar.api.batch.sensor.SensorContext;
import org.sonar.api.scanner.ScannerSide;
import org.sonar.iac.helm.utils.ExecutableHelper;
import org.sonar.iac.helm.utils.OperatingSystemUtils;
import org.sonarsource.api.sonarlint.SonarLintSide;

import static org.sonar.iac.helm.HelmEvaluator.HELM_FOR_IAC_EXECUTABLE;

/**
 * Extracts the executable of the host from the plugin JAR, where the plugin is not packaged as a ZIP or the runtime does not
 * download its static resources: SonarQube for IDE, and the products before plugin API 14.2.
 */
@ScannerSide
@SonarLintSide(lifespan = SonarLintSide.INSTANCE)
public class ClasspathHelmExecutableProvider implements HelmExecutableProvider {
  private static final Logger LOG = LoggerFactory.getLogger(ClasspathHelmExecutableProvider.class);

  @Override
  public Optional<String> executable(SensorContext context, File workingDir) throws IOException {
    var platform = OperatingSystemUtils.getCurrentPlatformIfSupported();
    if (platform.isEmpty()) {
      return Optional.empty();
    }
    return extractFromClasspath(platform.get(), workingDir);
  }

  /**
   * @param platform one of {@link OperatingSystemUtils#SUPPORTED_PLATFORMS}
   * @return the executable extracted from the plugin JAR, or empty if the JAR does not hold it, as in a ZIP plugin
   */
  static Optional<String> extractFromClasspath(String platform, File workingDir) throws IOException {
    var executable = HELM_FOR_IAC_EXECUTABLE + "-" + platform;
    if (!ExecutableHelper.isOnClasspath(executable)) {
      LOG.debug("The plugin JAR does not hold {}", executable);
      return Optional.empty();
    }
    LOG.debug("Extracting {} from the plugin JAR", executable);
    return Optional.of(ExecutableHelper.extractFromClasspath(workingDir, executable));
  }
}
