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
package org.sonar.iac.common.extension;

import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.sonar.api.batch.sensor.SensorContext;
import org.sonar.iac.common.extension.visitors.ChecksVisitor;

/**
 * Detects a Dependabot or Renovate configuration at the project root, which keeps image tags and digests in sync.
 * The project is probed at most once per instance, so a sensor filtering several check lists shares one instance.
 * <pre>{@code
 * var bots = new DependencyManagementBots(sensorContext);
 * var activeChecks = bots.withoutRuleIfConfigured(ChecksVisitor.activeChecks(checks), "S8431");
 * var inlineChecks = bots.withoutRuleIfConfigured(ChecksVisitor.activeChecks(otherChecks), "S8431");
 * }</pre>
 */
public final class DependencyManagementBots {

  private static final Set<String> CONFIG_PATHS = Set.of(
    ".github/dependabot.yml",
    ".github/dependabot.yaml",
    "renovate.json",
    "renovate.jsonc",
    "renovate.json5",
    ".github/renovate.json",
    ".github/renovate.jsonc",
    ".github/renovate.json5",
    ".gitlab/renovate.json",
    ".gitlab/renovate.jsonc",
    ".gitlab/renovate.json5",
    ".renovaterc",
    ".renovaterc.json",
    ".renovaterc.jsonc",
    ".renovaterc.json5");

  private final SensorContext sensorContext;
  @Nullable
  private Boolean configured;

  public DependencyManagementBots(SensorContext sensorContext) {
    this.sensorContext = sensorContext;
  }

  /**
   * Drops the checks of the rule when a bot configuration is indexed; the file system is read only when the rule is active.
   */
  public List<ChecksVisitor.ActiveCheck> withoutRuleIfConfigured(List<ChecksVisitor.ActiveCheck> activeChecks, String ruleKey) {
    var ruleActive = activeChecks.stream().anyMatch(activeCheck -> ruleKey.equals(activeCheck.ruleKey().rule()));
    if (!ruleActive || !isConfigured()) {
      return activeChecks;
    }
    return activeChecks.stream()
      .filter(activeCheck -> !ruleKey.equals(activeCheck.ruleKey().rule()))
      .toList();
  }

  private boolean isConfigured() {
    if (configured == null) {
      configured = probe(sensorContext);
    }
    return configured;
  }

  private static boolean probe(SensorContext sensorContext) {
    if (SonarRuntimeUtils.isSonarLintContext(sensorContext.runtime())) {
      // hasRelativePath throws in SQ-IDE, and its filesystem only holds the
      // files under analysis, so a bot config would never be indexed there.
      return false;
    }
    var fileSystem = sensorContext.fileSystem();
    var predicates = fileSystem.predicates();
    return CONFIG_PATHS.stream()
      .anyMatch(path -> fileSystem.hasFiles(predicates.hasRelativePath(path)));
  }
}
