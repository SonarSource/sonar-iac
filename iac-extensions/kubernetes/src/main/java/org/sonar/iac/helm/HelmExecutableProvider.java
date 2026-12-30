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
import org.sonar.api.batch.sensor.SensorContext;

/**
 * Provides the {@value HelmEvaluator#HELM_FOR_IAC_EXECUTABLE} executable of the host for {@link HelmEvaluator}.
 * From plugin API 14.2, {@link org.sonar.iac.kubernetes.plugin.KubernetesExtension} registers {@link FetchingHelmExecutableProvider}
 * on the scanners and {@link SonarLintHelmExecutableProvider} in SonarQube for IDE, which can download static resources; before,
 * it registers {@link ClasspathHelmExecutableProvider}.
 */
public interface HelmExecutableProvider {

  /**
   * @param workingDir a directory of the analysis where the executable can be written
   * @return the absolute path of the executable, or empty when there is none for this host: Helm files are then not evaluated
   * @throws IOException if the executable cannot be written to {@code workingDir}
   */
  Optional<String> executable(SensorContext context, File workingDir) throws IOException;
}
