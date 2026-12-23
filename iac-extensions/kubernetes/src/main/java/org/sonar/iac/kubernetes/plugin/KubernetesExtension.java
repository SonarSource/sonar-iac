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

import org.sonar.api.Plugin;
import org.sonar.api.SonarProduct;
import org.sonar.api.SonarRuntime;
import org.sonar.api.utils.Version;
import org.sonar.iac.helm.ClasspathHelmExecutableProvider;
import org.sonar.iac.helm.FetchingHelmExecutableProvider;
import org.sonar.iac.helm.HelmEvaluator;
import org.sonar.iac.kubernetes.plugin.kustomization.KustomizationInfoProvider;
import org.sonar.iac.kubernetes.plugin.kustomization.KustomizationSensor;

public class KubernetesExtension {

  public static final String REPOSITORY_KEY = "kubernetes";
  /**
   * Plugin API version from which the scanner can download the static resources of a plugin ZIP.
   */
  static final Version RESOURCE_FETCHER_API_VERSION = Version.create(14, 2);

  private KubernetesExtension() {
  }

  public static void define(Plugin.Context context) {
    if (context.getRuntime().getProduct() == SonarProduct.SONARLINT) {
      context.addExtension(SonarLintFileListener.class);
    }
    context.addExtensions(
      // Kustomization support
      KustomizationInfoProvider.class,
      KustomizationSensor.class,
      // Language
      KubernetesLanguage.class,
      // Sensor
      KubernetesSensor.class,
      // Rules and profiles
      KubernetesRulesDefinition.class,
      KubernetesProfileDefinition.class,
      // Other extensions
      HelmEvaluator.class);
    if (canFetchStaticResources(context.getRuntime())) {
      context.addExtension(FetchingHelmExecutableProvider.class);
    } else {
      context.addExtension(ClasspathHelmExecutableProvider.class);
    }
    context.addExtensions(KubernetesSettings.getProperties());
  }

  /**
   * FetchingHelmExecutableProvider refers to classes of plugin API 14.2, so it must not be loaded before. In SonarQube for IDE,
   * the executable comes from the plugin JAR.
   */
  static boolean canFetchStaticResources(SonarRuntime runtime) {
    return runtime.getProduct() != SonarProduct.SONARLINT && runtime.getApiVersion().isGreaterThanOrEqual(RESOURCE_FETCHER_API_VERSION);
  }
}
