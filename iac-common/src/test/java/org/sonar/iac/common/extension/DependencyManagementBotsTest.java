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

import com.sonarsource.scanner.engine.sensor.test.fixtures.SensorContextTester;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.sonar.api.batch.sensor.SensorContext;
import org.sonar.api.rule.RuleKey;
import org.sonar.iac.common.api.checks.IacCheck;
import org.sonar.iac.common.extension.visitors.ChecksVisitor.ActiveCheck;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.sonar.iac.common.testing.IacTestUtils.SONARLINT_RUNTIME_9_9;
import static org.sonar.iac.common.testing.IacTestUtils.SQS_HIDDEN_FILES_SUPPORTED_API_VERSION;
import static org.sonar.iac.common.testing.IacTestUtils.inputFile;

class DependencyManagementBotsTest {

  private static final String RULE = "S8431";
  private static final ActiveCheck BOT_MANAGED = activeCheck("docker", RULE);
  private static final ActiveCheck OTHER = activeCheck("docker", "S1135");

  @TempDir
  Path baseDir;

  private SensorContextTester context;

  @BeforeEach
  void setUp() {
    context = SensorContextTester.create(baseDir);
    context.setRuntime(SQS_HIDDEN_FILES_SUPPORTED_API_VERSION);
  }

  @ParameterizedTest
  @ValueSource(strings = {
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
    ".renovaterc.json5"})
  void shouldDropRuleWhenBotConfigurationIsIndexed(String relativePath) {
    index(relativePath);

    assertThat(new DependencyManagementBots(context).withoutRuleIfConfigured(List.of(BOT_MANAGED, OTHER), RULE)).containsExactly(OTHER);
  }

  @ParameterizedTest
  @ValueSource(strings = {"docs/renovate.json", "sub/.github/dependabot.yml", "dependabot.yml", ".github/renovate.yml"})
  void shouldKeepRuleWhenConfigurationIsNotAtBotLocation(String relativePath) {
    index(relativePath);

    assertThat(new DependencyManagementBots(context).withoutRuleIfConfigured(List.of(BOT_MANAGED, OTHER), RULE)).containsExactly(BOT_MANAGED, OTHER);
  }

  @Test
  void shouldKeepRuleWhenBotConfigurationIsOnlyOnDisk() throws IOException {
    Files.writeString(baseDir.resolve("renovate.json"), "{}");

    assertThat(new DependencyManagementBots(context).withoutRuleIfConfigured(List.of(BOT_MANAGED, OTHER), RULE)).containsExactly(BOT_MANAGED, OTHER);
  }

  // Compose runs Docker checks under its own repository, so the rule is matched by key in any repository.
  @Test
  void shouldDropEveryCheckOfRuleAcrossRepositoriesAndKeepOrderOfOthers() {
    index("renovate.json");
    var otherFirst = activeCheck("dockercompose", "S6596");
    var composeBotManaged = activeCheck("dockercompose", RULE);

    var activeChecks = List.of(otherFirst, BOT_MANAGED, OTHER, composeBotManaged);

    assertThat(new DependencyManagementBots(context).withoutRuleIfConfigured(activeChecks, RULE)).containsExactly(otherFirst, OTHER);
  }

  // A sensor filters its own and its inline check lists through one instance, so the project is probed once whatever the outcome.
  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void shouldProbeProjectOnceAcrossCalls(boolean configured) {
    if (configured) {
      index("renovate.json");
    }
    var contextSpy = spy(context);
    var dependencyManagementBots = new DependencyManagementBots(contextSpy);

    var first = dependencyManagementBots.withoutRuleIfConfigured(List.of(BOT_MANAGED, OTHER), RULE);
    var second = dependencyManagementBots.withoutRuleIfConfigured(List.of(activeCheck("dockercompose", RULE)), RULE);

    assertThat(first).hasSize(configured ? 1 : 2);
    assertThat(second).hasSize(configured ? 0 : 1);
    verify(contextSpy, times(1)).fileSystem();
  }

  @Test
  void shouldNotReadFileSystemWhenRuleIsInactive() {
    var sensorContext = mock(SensorContext.class);
    when(sensorContext.runtime()).thenReturn(SQS_HIDDEN_FILES_SUPPORTED_API_VERSION);

    assertThat(new DependencyManagementBots(sensorContext).withoutRuleIfConfigured(List.of(OTHER), RULE)).containsExactly(OTHER);
    verify(sensorContext, never()).fileSystem();
  }

  @Test
  void shouldKeepRuleAndNotReadFileSystemInSonarLint() {
    var sensorContext = mock(SensorContext.class);
    when(sensorContext.runtime()).thenReturn(SONARLINT_RUNTIME_9_9);

    assertThat(new DependencyManagementBots(sensorContext).withoutRuleIfConfigured(List.of(BOT_MANAGED, OTHER), RULE)).containsExactly(BOT_MANAGED, OTHER);
    verify(sensorContext, never()).fileSystem();
  }

  private void index(String relativePath) {
    context.fileSystem().add(inputFile(relativePath, baseDir, "{}", null, relativePath.startsWith(".")));
  }

  private static ActiveCheck activeCheck(String repository, String rule) {
    return new ActiveCheck(RuleKey.of(repository, rule), mock(IacCheck.class));
  }
}
