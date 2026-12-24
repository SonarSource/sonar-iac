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
package org.sonar.iac.docker.checks;

import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

class ExecutableNotOwnedByRootCheckTest {

  @Test
  void test_add_copy() {
    DockerVerifier.verify("ExecutableNotOwnedByRootCheck/add_copy.dockerfile", new ExecutableNotOwnedByRootCheck());
  }

  private static Stream<Arguments> provideArgumentsForNonRootAtIdTest() {
    int userIndex = 0;
    int groupIndex = 1;
    return Stream.of(
      Arguments.of("", userIndex, false),
      Arguments.of("", groupIndex, false),
      Arguments.of(":", userIndex, false),
      Arguments.of(":", groupIndex, false),
      Arguments.of(":x", userIndex, false),
      Arguments.of(":x", groupIndex, true),
      Arguments.of(":root", userIndex, false),
      Arguments.of(":root", groupIndex, false),
      Arguments.of("x:", userIndex, true),
      Arguments.of("x:", groupIndex, false),
      Arguments.of("root:", userIndex, false),
      Arguments.of("root:", groupIndex, false),
      Arguments.of("root:x", userIndex, false),
      Arguments.of("root:x", groupIndex, true),
      Arguments.of("x:root", userIndex, true),
      Arguments.of("x:root", groupIndex, false),
      Arguments.of("root:root", userIndex, false),
      Arguments.of("root:root", groupIndex, false),
      Arguments.of("x:x", userIndex, true),
      Arguments.of("x:x", groupIndex, true));
  }

  @ParameterizedTest
  @MethodSource("provideArgumentsForNonRootAtIdTest")
  void nonRootAtIdTest(String chownValue, int indexToCheck, boolean expectedResult) {
    boolean isNonRootAtId = ExecutableNotOwnedByRootCheck.isNonRootAtId(chownValue, indexToCheck);
    assertThat(isNonRootAtId).isEqualTo(expectedResult);
  }
}
