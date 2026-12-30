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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.sonar.api.scanner.ResourceFetcher;
import org.sonarsource.api.sonarlint.SonarLintSide;

import static org.sonar.iac.common.warnings.DefaultAnalysisWarningsWrapper.NOOP_ANALYSIS_WARNINGS;

/**
 * {@link FetchingHelmExecutableProvider} for SonarQube for IDE, which provides no analysis warnings. sonarlint-core downloads the
 * archive from the connection in connected mode, and from binaries.sonarsource.com in standalone mode; when it cannot, the
 * executable is extracted from the plugin JAR.
 * <p>
 * Each analysis engine of sonarlint-core, the standalone one and one per connection, has its own {@link ResourceFetcher}, so the
 * provider lives as long as the engine.
 */
@SonarLintSide(lifespan = SonarLintSide.INSTANCE)
public class SonarLintHelmExecutableProvider extends FetchingHelmExecutableProvider {
  private static final Logger LOG = LoggerFactory.getLogger(SonarLintHelmExecutableProvider.class);

  public SonarLintHelmExecutableProvider(ResourceFetcher resourceFetcher) {
    super(resourceFetcher, NOOP_ANALYSIS_WARNINGS);
  }

  /**
   * Used by sonarlint-core before 12.5, which provides plugin API 14.3 but no {@link ResourceFetcher}: the executable can only
   * come from the plugin JAR.
   */
  public SonarLintHelmExecutableProvider() {
    super(null, NOOP_ANALYSIS_WARNINGS);
  }

  /**
   * sonarlint-core cannot download the resources of a plugin installed as a JAR: in standalone mode while it lists no resource of
   * the plugin, and in connected mode to a server that installs the JAR. Every analysis then takes the executable from the plugin
   * JAR, so the failure is only logged at DEBUG level.
   */
  @Override
  protected void logDownloadFailure(String resource, RuntimeException e) {
    LOG.debug("Cannot download {}: {}", resource, e.getMessage(), e);
  }
}
