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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.slf4j.event.Level;
import org.sonar.api.batch.sensor.SensorContext;
import org.sonar.api.testfixtures.log.LogTesterJUnit5;
import org.sonar.iac.helm.utils.ExecutableHelper;
import org.sonar.iac.helm.utils.OperatingSystemUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

class ClasspathHelmExecutableProviderTest {
  @RegisterExtension
  LogTesterJUnit5 logTester = new LogTesterJUnit5().setLevel(Level.DEBUG);

  @TempDir
  File workingDir;

  private final SensorContext context = mock(SensorContext.class);
  private final ClasspathHelmExecutableProvider classpathHelmExecutableProvider = new ClasspathHelmExecutableProvider();

  @Test
  void shouldExtractExecutableOfHostFromJar() throws IOException {
    var executableName = "sonar-helm-for-iac-" + OperatingSystemUtils.getCurrentPlatformIfSupported().orElseThrow();

    var executable = classpathHelmExecutableProvider.executable(context, workingDir);

    var expected = new File(workingDir, executableName);
    assertThat(executable).contains(expected.getAbsolutePath());
    assertThat(expected).isFile().canRead();
    assertThat(logTester.logs(Level.DEBUG)).contains("Extracting " + executableName + " from the plugin JAR");
  }

  @Test
  void shouldProvideNoExecutableWhenJarDoesNotHoldIt() throws IOException {
    try (var executableHelper = mockStatic(ExecutableHelper.class, Mockito.CALLS_REAL_METHODS)) {
      executableHelper.when(() -> ExecutableHelper.isOnClasspath("sonar-helm-for-iac-linux-arm64")).thenReturn(false);

      var executable = ClasspathHelmExecutableProvider.extractFromClasspath("linux-arm64", workingDir);

      assertThat(executable).isEmpty();
    }
    assertThat(workingDir).isEmptyDirectory();
    assertThat(logTester.logs(Level.DEBUG)).contains("The plugin JAR does not hold sonar-helm-for-iac-linux-arm64");
  }

  @Test
  void shouldProvideNoExecutableOnUnsupportedPlatform() throws IOException {
    try (var operatingSystemUtils = mockStatic(OperatingSystemUtils.class)) {
      operatingSystemUtils.when(OperatingSystemUtils::getCurrentPlatformIfSupported).thenReturn(Optional.empty());

      var executable = classpathHelmExecutableProvider.executable(context, workingDir);

      assertThat(executable).isEmpty();
    }
    assertThat(workingDir).isEmptyDirectory();
  }
}
