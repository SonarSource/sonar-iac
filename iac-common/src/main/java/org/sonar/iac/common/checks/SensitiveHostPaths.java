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

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.sonar.iac.common.api.tree.Tree;

/**
 * Host paths that containers should not mount, shared by the Kubernetes, Ansible and Docker Compose checks of S6433.
 * <pre>{@code
 * SensitiveHostPaths.isSensitive("/etc/nginx:/etc/nginx:ro"); // true
 * SensitiveHostPaths.isSensitive("./config:/config");        // false
 * hostPath.attribute("path").reportIfValue(SensitiveHostPaths::isSensitive, message);
 * }</pre>
 */
public final class SensitiveHostPaths {

  private static final List<String> PREFIXES = List.of("/bin", "/boot", "/etc", "/home", "/root", "/sbin", "/usr", "/var");

  private SensitiveHostPaths() {
  }

  /**
   * Whether the text starts with a sensitive host directory.
   * A plain prefix test without a path boundary, so {@code /etcd-data} matches {@code /etc}; all sensors share this behavior.
   */
  public static boolean isSensitive(String path) {
    return PREFIXES.stream().anyMatch(path::startsWith);
  }

  /**
   * Whether the tree is a text value that starts with a sensitive host directory; other trees and {@code null} are not sensitive.
   */
  public static boolean isSensitive(@Nullable Tree tree) {
    return TextUtils.matchesValue(tree, SensitiveHostPaths::isSensitive).isTrue();
  }
}
