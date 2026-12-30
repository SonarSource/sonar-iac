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
package org.sonar.iac.cloudformation.checks;

import org.junit.jupiter.api.Test;
import org.sonar.iac.common.testing.Verifier;

import static org.sonar.iac.common.api.tree.impl.TextRanges.range;

class GitHubOidcTrustCheckTest {

  private static final String MESSAGE = "Make sure this GitHub Actions trust is restricted to the intended execution contexts.";

  private final GitHubOidcTrustCheck gitHubOidcTrustCheck = new GitHubOidcTrustCheck();

  @Test
  void shouldRaiseOnWildcardSubjectsInYaml() {
    CloudformationVerifier.verify("GitHubOidcTrustCheck/test.yaml", gitHubOidcTrustCheck);
  }

  @Test
  void shouldRaiseOnWildcardSubjectsInJson() {
    CloudformationVerifier.verify("GitHubOidcTrustCheck/test.json", gitHubOidcTrustCheck,
      new Verifier.Issue(range(31, 61, 31, 94), MESSAGE),
      new Verifier.Issue(range(58, 20, 58, 70), MESSAGE),
      new Verifier.Issue(range(85, 22, 85, 109), MESSAGE),
      new Verifier.Issue(range(111, 20, 111, 93), MESSAGE));
  }
}
