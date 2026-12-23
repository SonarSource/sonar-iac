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
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.apache.commons.io.FileUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.event.Level;
import org.sonar.api.testfixtures.log.LogTesterJUnit5;
import org.sonar.iac.kubernetes.plugin.KubernetesSettings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.sonar.iac.common.testing.ThreadUtils.activeCreatedThreadsName;

@Isolated
class HelmEvaluatorThreadTest {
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
  void shouldNotLeakThread() throws IOException {
    var threadsBefore = activeCreatedThreadsName();
    var helmEvaluator = HelmEvaluatorTestUtils.helmEvaluator(tempDir);
    helmEvaluator.start();
    helmEvaluator.initialize(HelmEvaluatorTestUtils.SENSOR_CONTEXT);

    var templateDependencies = Map.of("values.yaml", "container:\n  port: 8080", "Chart.yaml", "name: foo");
    helmEvaluator.evaluateTemplate("templates/my_file.yaml", "containerPort: {{ .Values.container.port }}", templateDependencies, KubernetesSettings.HELM_MAX_MEMORY_DEFAULT_MB);
    helmEvaluator.stop();
    // pollInSameThread(): the default Awaitility poll executor runs the condition on its own
    // background thread, which would itself show up in activeCreatedThreadsName() and break this check.
    await().pollInSameThread().atMost(5, TimeUnit.SECONDS)
      .untilAsserted(() -> assertThat(activeCreatedThreadsName()).isEqualTo(threadsBefore));
    assertThat(logTester.logs(Level.DEBUG))
      .hasSize(2)
      .anyMatch(s -> s.startsWith("Extracting sonar-helm-for-iac-"))
      .anyMatch(s -> s.startsWith("Preparing Helm analysis with "));
  }
}
