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

import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.sonar.api.PropertyType;
import org.sonar.api.config.Configuration;
import org.sonar.api.config.PropertyDefinition;
import org.sonar.api.config.PropertyDefinition.ConfigScope;

public class KubernetesSettings {

  private static final Logger LOG = LoggerFactory.getLogger(KubernetesSettings.class);

  private static final String KUBERNETES_CATEGORY = "Kubernetes";
  private static final String GENERAL_SUBCATEGORY = "General";

  public static final String ACTIVATION_KEY = "sonar.kubernetes.activate";
  public static final String HELM_ACTIVATION_KEY = "sonar.kubernetes.helm.activate";
  /** Hidden: not a {@link PropertyDefinition}, so it is not shown in the UI. */
  public static final String HELM_MAX_MEMORY_KEY = "sonar.kubernetes.helm.maxMemory";
  public static final int HELM_MAX_MEMORY_DEFAULT_MB = 4096;
  static final int HELM_MAX_MEMORY_MIN_MB = 128;
  private static final String ACTIVATION_DEFAULT_VALUE = "true";
  private static final String HELM_ACTIVATION_DEFAULT_VALUE = "true";

  private KubernetesSettings() {
  }

  public static List<PropertyDefinition> getProperties() {
    return List.of(
      PropertyDefinition.builder(ACTIVATION_KEY)
        .index(1)
        .defaultValue(ACTIVATION_DEFAULT_VALUE)
        .name("Activate Kubernetes analysis")
        .description("Activate analysis of Yaml files recognized as Kubernetes files.")
        .type(PropertyType.BOOLEAN)
        .onConfigScopes(ConfigScope.PROJECT)
        .category(KUBERNETES_CATEGORY)
        .subCategory(GENERAL_SUBCATEGORY)
        .build(),
      PropertyDefinition.builder(HELM_ACTIVATION_KEY)
        .index(1)
        .defaultValue(HELM_ACTIVATION_DEFAULT_VALUE)
        .name("Activate Kubernetes Helm analysis")
        .description("Activate analysis of Helm content detected in Kubernetes files.")
        .type(PropertyType.BOOLEAN)
        .onConfigScopes(ConfigScope.PROJECT)
        .category(KUBERNETES_CATEGORY)
        .subCategory(GENERAL_SUBCATEGORY)
        .build());
  }

  /** Memory limit in MB of one Helm evaluation; missing, non-numeric and too small values give the default. */
  public static int helmMaxMemoryMb(Configuration config) {
    return configuredHelmMaxMemoryMb(config).orElse(HELM_MAX_MEMORY_DEFAULT_MB);
  }

  public static void warnOnInvalidHelmMaxMemory(Configuration config) {
    config.get(HELM_MAX_MEMORY_KEY)
      .filter(value -> parseHelmMaxMemoryMb(value).isEmpty())
      .ifPresent(value -> LOG.warn("Invalid value '{}' of {}: expected a whole number of at least {} (MB), using the default of {} MB",
        value, HELM_MAX_MEMORY_KEY, HELM_MAX_MEMORY_MIN_MB, HELM_MAX_MEMORY_DEFAULT_MB));
  }

  private static Optional<Integer> configuredHelmMaxMemoryMb(Configuration config) {
    return config.get(HELM_MAX_MEMORY_KEY).flatMap(KubernetesSettings::parseHelmMaxMemoryMb);
  }

  private static Optional<Integer> parseHelmMaxMemoryMb(String value) {
    try {
      var megabytes = Integer.parseInt(value.trim());
      return megabytes >= HELM_MAX_MEMORY_MIN_MB ? Optional.of(megabytes) : Optional.empty();
    } catch (NumberFormatException e) {
      return Optional.empty();
    }
  }

}
