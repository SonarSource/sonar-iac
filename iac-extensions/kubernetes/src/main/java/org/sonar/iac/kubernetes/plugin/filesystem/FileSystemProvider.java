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
import java.util.List;
import java.util.Map;
import org.sonar.iac.kubernetes.visitors.HelmInputFileContext;

public interface FileSystemProvider {
  List<String> LINE_SEPARATORS = List.of("\n", "\r\n", "\r", "\u2028", "\u2029");

  Map<String, String> inputFilesForHelm(HelmInputFileContext inputFileContext);

  static String normalizeToUnixPathSeparator(String filename) {
    // Only translate the platform's own path separator (e.g. backslash on Windows).
    // A literal backslash character in a filename on a POSIX system is not a path
    // separator and must not be rewritten, otherwise two distinct files could collide
    // under the same normalized key.
    return filename.replace(File.separatorChar, '/');
  }

  static boolean containsLineBreak(String filename) {
    return LINE_SEPARATORS.stream().anyMatch(filename::contains);
  }
}
