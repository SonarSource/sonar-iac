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
package org.sonar.iac.kubernetes.plugin.filesystem;

import java.io.File;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import static org.assertj.core.api.Assertions.assertThat;

class FileSystemProviderTest {

  @Test
  void shouldReplacePlatformSeparatorWithUnixSeparator() {
    var filename = "templates" + File.separator + "sub" + File.separator + "pod.yaml";

    assertThat(FileSystemProvider.normalizeToUnixPathSeparator(filename)).isEqualTo("templates/sub/pod.yaml");
  }

  @Test
  void shouldKeepUnixSeparator() {
    assertThat(FileSystemProvider.normalizeToUnixPathSeparator("templates/pod.yaml")).isEqualTo("templates/pod.yaml");
  }

  // On POSIX systems a backslash is a regular file name character, not a path separator
  @DisabledOnOs(OS.WINDOWS)
  @Test
  void shouldKeepLiteralBackslashInFileNameOnPosix() {
    var normalizedBackslashName = FileSystemProvider.normalizeToUnixPathSeparator("templates\\a.yaml");
    var normalizedNestedName = FileSystemProvider.normalizeToUnixPathSeparator("templates/a.yaml");

    assertThat(normalizedBackslashName)
      .isEqualTo("templates\\a.yaml")
      .isNotEqualTo(normalizedNestedName);
  }

  @EnabledOnOs(OS.WINDOWS)
  @Test
  void shouldReplaceBackslashOnWindows() {
    assertThat(FileSystemProvider.normalizeToUnixPathSeparator("templates\\a.yaml")).isEqualTo("templates/a.yaml");
  }
}
