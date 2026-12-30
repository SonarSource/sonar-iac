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
package org.sonar.iac.terraform.checks.aws;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.sonar.iac.common.testing.Verifier;
import org.sonar.iac.terraform.checks.TerraformVerifier;
import org.sonar.iac.terraform.parser.HclParser;

import static org.sonar.iac.common.api.tree.impl.TextRanges.range;

class GitHubOidcTrustCheckTest {

  private static final String MESSAGE = "Make sure this GitHub Actions trust is restricted to the intended execution contexts.";

  private final GitHubOidcTrustCheck gitHubOidcTrustCheck = new GitHubOidcTrustCheck();

  @Test
  void shouldRaiseOnWildcardSubjectsInPolicyDocuments() {
    TerraformVerifier.verify("GitHubOidcTrustCheck/policy_document.tf", gitHubOidcTrustCheck);
  }

  @Test
  void shouldRaiseOnWildcardSubjectsInJsonencodeTrustPolicies() {
    TerraformVerifier.verify("GitHubOidcTrustCheck/role.tf", gitHubOidcTrustCheck);
  }

  /**
   * A comment would make the heredoc invalid JSON, so the expected issues are listed here.
   */
  @Test
  void shouldRaiseOnWildcardSubjectsInHeredocTrustPolicies() {
    Verifier.verify(new HclParser(), Path.of("src/test/resources/checks/GitHubOidcTrustCheck/heredoc.tf"), gitHubOidcTrustCheck,
      new Verifier.Issue(range(14, 12, 14, 51), MESSAGE),
      new Verifier.Issue(range(37, 69, 37, 129), MESSAGE));
  }
}
