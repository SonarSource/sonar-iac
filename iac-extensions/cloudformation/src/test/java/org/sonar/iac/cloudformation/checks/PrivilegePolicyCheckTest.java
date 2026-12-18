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

import static org.sonar.iac.common.testing.Verifier.issue;

class PrivilegePolicyCheckTest {

  @Test
  void shouldReportAdministratorAccessAttachments() {
    CloudformationVerifier.verify("PrivilegePolicyCheck/managedPolicies.yaml", new PrivilegePolicyCheck());
  }

  @Test
  void shouldReportJsonAttachmentsOnTheirExpression() {
    CloudformationVerifier.verify("PrivilegePolicyCheck/managedPolicies.json", new PrivilegePolicyCheck(),
      issue(7, 10, 7, 55),
      issue(8, 11, 8, 81),
      issue(9, 11, 9, 104));
  }

  @Test
  void test() {
    CloudformationVerifier.verify("PrivilegePolicyCheck/test.yaml", new PrivilegePolicyCheck());
  }
}
