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

import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.sonar.api.batch.sensor.SensorContext;
import org.sonar.iac.helm.HelmEvaluator;
import org.sonar.iac.kubernetes.visitors.HelmInputFileContext;

import static org.mockito.Mockito.mock;

/**
 * The test helper allows to simulate the template processing for Helm charts.
 * The expected output of the file evaluation can be provided.
 * All other functionalities of the HelmProcessor can be tested without the need to mock every behaviour.
 */
public class TestHelmProcessor extends HelmProcessor {

  static String SINGLE_INPUT = "SingleInputKey";

  final Map<String, String> expectedInputOutputMapping;

  public TestHelmProcessor(String expectedOutput) {
    this(Map.of(SINGLE_INPUT, expectedOutput));
  }

  public TestHelmProcessor(Map<String, String> expectedInputOutputMapping) {
    super(mock(HelmEvaluator.class), null, mock(KubernetesParserStatistics.class));
    this.expectedInputOutputMapping = expectedInputOutputMapping;
  }

  @Override
  public void initialize(SensorContext sensorContext) {
    // do nothing
  }

  @Override
  public boolean isHelmEvaluatorInitialized() {
    return true;
  }

  @Nullable
  @Override
  String processHelmTemplate(String source, HelmInputFileContext inputFileContext) {
    if (expectedInputOutputMapping.containsKey(SINGLE_INPUT)) {
      return expectedInputOutputMapping.get(SINGLE_INPUT);
    } else {
      return expectedInputOutputMapping.get(source);
    }
  }
}
