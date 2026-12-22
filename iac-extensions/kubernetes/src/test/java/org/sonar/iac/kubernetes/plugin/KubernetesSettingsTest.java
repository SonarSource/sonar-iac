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
package org.sonar.iac.kubernetes.plugin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.event.Level;
import org.sonar.api.config.PropertyDefinition;
import org.sonar.api.testfixtures.log.LogTesterJUnit5;
import org.sonar.scanner.plugin.api.impl.config.MapSettings;

import static org.assertj.core.api.Assertions.assertThat;

class KubernetesSettingsTest {

  @RegisterExtension
  private final LogTesterJUnit5 logTester = new LogTesterJUnit5().setLevel(Level.DEBUG);

  @Test
  void shouldNotExposeMaxMemoryAsPropertyDefinition() {
    assertThat(KubernetesSettings.getProperties())
      .extracting(PropertyDefinition::key)
      .doesNotContain(KubernetesSettings.HELM_MAX_MEMORY_KEY);
  }

  @Test
  void shouldUseDefaultMaxMemoryWhenNotConfigured() {
    var config = new MapSettings().asConfig();

    assertThat(KubernetesSettings.helmMaxMemoryMb(config)).isEqualTo(4096);
    KubernetesSettings.warnOnInvalidHelmMaxMemory(config);
    assertThat(logTester.logs(Level.WARN)).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"128", "512", " 2048 "})
  void shouldUseConfiguredMaxMemory(String value) {
    var config = new MapSettings().setProperty(KubernetesSettings.HELM_MAX_MEMORY_KEY, value).asConfig();

    assertThat(KubernetesSettings.helmMaxMemoryMb(config)).isEqualTo(Integer.parseInt(value.trim()));
    KubernetesSettings.warnOnInvalidHelmMaxMemory(config);
    assertThat(logTester.logs(Level.WARN)).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"127", "0", "-1", "abc", "1.5", "99999999999"})
  void shouldFallBackToDefaultAndWarnForInvalidMaxMemory(String value) {
    var config = new MapSettings().setProperty(KubernetesSettings.HELM_MAX_MEMORY_KEY, value).asConfig();

    assertThat(KubernetesSettings.helmMaxMemoryMb(config)).isEqualTo(4096);
    KubernetesSettings.warnOnInvalidHelmMaxMemory(config);
    assertThat(logTester.logs(Level.WARN)).containsExactly(
      "Invalid value '" + value + "' of sonar.kubernetes.helm.maxMemory: expected a whole number of at least 128 (MB), using the default of 4096 MB");
  }
}
