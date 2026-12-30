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

import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.sonar.api.Plugin;
import org.sonar.api.SonarEdition;
import org.sonar.api.SonarQubeSide;
import org.sonar.api.SonarRuntime;
import org.sonar.api.utils.Version;
import org.sonar.iac.common.testing.AbstractExtensionTest;
import org.sonar.iac.helm.ClasspathHelmExecutableProvider;
import org.sonar.iac.helm.FetchingHelmExecutableProvider;
import org.sonar.iac.helm.SonarLintHelmExecutableProvider;
import org.sonar.scanner.plugin.api.impl.internal.SonarRuntimeImpl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.sonar.iac.common.testing.IacTestUtils.SONARLINT_RUNTIME_9_9;

class KubernetesExtensionTest extends AbstractExtensionTest {

  private static final Version VERSION_9_5 = Version.create(9, 5);

  @Override
  protected SonarRuntime sonarQubeRuntime() {
    return SonarRuntimeImpl.forSonarQube(VERSION_9_5, SonarQubeSide.SCANNER, SonarEdition.COMMUNITY);
  }

  @Override
  protected SonarRuntime sonarLintRuntime() {
    return SONARLINT_RUNTIME_9_9;
  }

  @Override
  protected Consumer<Plugin.Context> extensionDefiner() {
    return KubernetesExtension::define;
  }

  @Override
  protected int extensionsCountOnSQ() {
    return 10;
  }

  @Override
  protected int extensionsCountOnSL() {
    return 11;
  }

  @Test
  void shouldFetchHelmExecutableFromPluginApi14Dot2() {
    var context = new Plugin.Context(SonarRuntimeImpl.forSonarQube(Version.create(14, 2), SonarQubeSide.SCANNER, SonarEdition.COMMUNITY));

    KubernetesExtension.define(context);

    assertThat(context.getExtensions())
      .contains(FetchingHelmExecutableProvider.class)
      .doesNotContain(ClasspathHelmExecutableProvider.class);
  }

  @Test
  void shouldExtractHelmExecutableFromJarBeforePluginApi14Dot2() {
    var context = new Plugin.Context(SonarRuntimeImpl.forSonarQube(Version.create(14, 1), SonarQubeSide.SCANNER, SonarEdition.COMMUNITY));

    KubernetesExtension.define(context);

    assertThat(context.getExtensions())
      .contains(ClasspathHelmExecutableProvider.class)
      .doesNotContain(FetchingHelmExecutableProvider.class);
  }

  @Test
  void shouldFetchHelmExecutableInSonarLintFromPluginApi14Dot2() {
    var context = new Plugin.Context(SonarRuntimeImpl.forSonarLint(Version.create(14, 2)));

    KubernetesExtension.define(context);

    assertThat(context.getExtensions())
      .contains(SonarLintHelmExecutableProvider.class)
      .doesNotContain(FetchingHelmExecutableProvider.class, ClasspathHelmExecutableProvider.class);
  }

  @Test
  void shouldExtractHelmExecutableFromJarInSonarLintBeforePluginApi14Dot2() {
    var context = new Plugin.Context(SonarRuntimeImpl.forSonarLint(Version.create(14, 1)));

    KubernetesExtension.define(context);

    assertThat(context.getExtensions())
      .contains(ClasspathHelmExecutableProvider.class)
      .doesNotContain(FetchingHelmExecutableProvider.class, SonarLintHelmExecutableProvider.class);
  }
}
