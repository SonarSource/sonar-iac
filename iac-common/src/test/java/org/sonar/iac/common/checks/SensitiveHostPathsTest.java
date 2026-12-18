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
package org.sonar.iac.common.checks;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.sonar.iac.common.api.tree.Tree;

import static org.assertj.core.api.Assertions.assertThat;
import static org.sonar.iac.common.checks.CommonTestUtils.TestTextTree.text;
import static org.sonar.iac.common.checks.CommonTestUtils.TestTree.tree;

class SensitiveHostPathsTest {

  @ParameterizedTest
  @ValueSource(strings = {
    // Each listed directory, alone and with a subpath.
    "/bin",
    "/boot/grub",
    "/etc",
    "/etc/init.d",
    "/home/user/project",
    "/root/.ssh",
    "/sbin/init",
    "/usr/local/bin",
    "/var",
    "/var/run/docker.sock",

    // A whole short-syntax mount string, as Ansible and Docker Compose pass it.
    "/etc:/host/etc:ro",

    // No path boundary: kept identical to the existing Kubernetes and Ansible behavior.
    "/etcd-data",
    "/variable"
  })
  void shouldReportPathsStartingWithSensitiveDirectory(String path) {
    assertThat(SensitiveHostPaths.isSensitive(path)).isTrue();
  }

  @ParameterizedTest
  @ValueSource(strings = {
    // Absolute paths outside the list, including the host root and a listed name deeper in the path.
    "",
    "/",
    "/proc",
    "/sys",
    "/opt/app",
    "/mnt/data",
    "/srv/etc",

    // Relative, home and interpolated paths are not resolved.
    "etc/log",
    "./etc",
    "~/.ssh",
    "${HOME}/.ssh"
  })
  void shouldNotReportOtherPaths(String path) {
    assertThat(SensitiveHostPaths.isSensitive(path)).isFalse();
  }

  @Test
  void shouldTestTextTreesOnly() {
    assertThat(SensitiveHostPaths.isSensitive(text("/etc"))).isTrue();
    assertThat(SensitiveHostPaths.isSensitive(text("./etc"))).isFalse();
    assertThat(SensitiveHostPaths.isSensitive(tree())).isFalse();
    assertThat(SensitiveHostPaths.isSensitive((Tree) null)).isFalse();
  }
}
