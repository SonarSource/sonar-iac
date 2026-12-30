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
package org.sonar.iac.common.checks.policy;

import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.sonar.iac.common.api.tree.TextTree;
import org.sonar.iac.common.api.tree.Tree;
import org.sonar.iac.common.checks.policy.Policy.Statement;
import org.sonar.iac.common.yaml.YamlParser;
import org.sonar.iac.common.yaml.tree.SequenceTree;

import static org.assertj.core.api.Assertions.assertThat;

class GitHubOidcTrustCheckUtilsTest {

  private static final Function<Tree, List<Tree>> ELEMENTS = tree -> tree instanceof SequenceTree sequence ? List.copyOf(sequence.elements()) : List.of(tree);

  @ParameterizedTest
  @CsvSource(delimiter = '|', value = {
    "{Effect: Allow, Principal: {Federated: provider}, Action: sts:AssumeRoleWithWebIdentity} | true",
    "{Effect: Allow, Principal: {Federated: provider}, Action: [sts:AssumeRole, sts:AssumeRoleWith*]} | true",
    "{Effect: Deny, Principal: {Federated: provider}, Action: sts:AssumeRoleWithWebIdentity} | false",
    "{Effect: Allow, Principal: {Service: ec2.amazonaws.com}, Action: sts:AssumeRoleWithWebIdentity} | false",
    "{Effect: Allow, Principal: {Federated: provider}, Action: sts:AssumeRole} | false",
    "{Effect: Allow, Principal: {Federated: provider}} | false",
  })
  void shouldRecognizeStatementsAllowingFederatedWebIdentities(String statement, boolean expected) {
    assertThat(GitHubOidcTrustCheckUtils.isWebIdentityAllow(new Statement(yaml(statement)), ELEMENTS)).isEqualTo(expected);
  }

  @Test
  void shouldReturnValuesOfWildcardSubjectConditions() {
    var conditions = yaml("""
      StringLike:
        token.actions.githubusercontent.com:sub: [repo:example-org/a:*, repo:example-org/b:*]
        token.actions.githubusercontent.com:aud: sts.*
      StringLikeIfExists: {token.actions.githubusercontent.com/example-enterprise:sub: repo:example-org/c:*}
      StringNotLike: {token.actions.githubusercontent.com:sub: repo:example-org/d:*}
      """);
    assertThat(GitHubOidcTrustCheckUtils.wildcardSubjectValues(conditions, ELEMENTS).map(value -> ((TextTree) value).value()))
      .containsExactly("repo:example-org/a:*", "repo:example-org/b:*", "repo:example-org/c:*");
  }

  @Test
  void shouldReturnNoSubjectValuesWhenAnExactSubjectConditionApplies() {
    var conditions = yaml("""
      StringLike: {token.actions.githubusercontent.com:sub: repo:example-org/a:*}
      StringEquals: {token.actions.githubusercontent.com:sub: repo:example-org/a:ref:refs/heads/main}
      """);
    assertThat(GitHubOidcTrustCheckUtils.wildcardSubjectValues(conditions, ELEMENTS)).isEmpty();
    assertThat(GitHubOidcTrustCheckUtils.wildcardSubjectValues(null, ELEMENTS)).isEmpty();
  }

  @Test
  void shouldReturnNoSubjectValuesWhenAnExactConditionIsOnTheSameKeyInOtherCase() {
    var conditions = yaml("""
      StringLike: {token.actions.githubusercontent.com:sub: repo:example-org/a:*}
      StringEqualsIfExists: {Token.Actions.GitHubUserContent.com:sub: repo:example-org/a:ref:refs/heads/main}
      """);
    assertThat(GitHubOidcTrustCheckUtils.wildcardSubjectValues(conditions, ELEMENTS)).isEmpty();
  }

  @Test
  void shouldReturnSubjectValuesWhenTheExactConditionIsOnAnotherIssuerKey() {
    var conditions = yaml("""
      StringLike: {token.actions.githubusercontent.com:sub: repo:example-org/a:*}
      StringEqualsIfExists: {ghes.example.com/_services/token:sub: repo:example-org/a:ref:refs/heads/main}
      ForAllValues:StringEquals: {token.actions.githubusercontent.com/example-enterprise:sub: repo:example-org/a:ref:refs/heads/main}
      """);
    assertThat(GitHubOidcTrustCheckUtils.wildcardSubjectValues(conditions, ELEMENTS).map(value -> ((TextTree) value).value()))
      .containsExactly("repo:example-org/a:*");
  }

  @ParameterizedTest
  @CsvSource({
    "sts:AssumeRoleWithWebIdentity, true",
    "STS:assumerolewithwebidentity, true",
    "sts:AssumeRoleWith*, true",
    "sts:*, true",
    "*, true",
    "sts:AssumeRoleWithWebIdentit?, true",
    "sts:AssumeRole, false",
    "sts:AssumeRoleWithSAML, false",
    "sts:AssumeRole.*, false",
  })
  void shouldMatchWebIdentityActionWithIamWildcards(String action, boolean expected) {
    assertThat(GitHubOidcTrustCheckUtils.matchesWebIdentityAction(action)).isEqualTo(expected);
  }

  @ParameterizedTest
  @CsvSource({
    "repo:example-org/example-repo:*, true",
    "repo:example-org/example-repo:ref:refs/heads/hotfix-?, true",
    "repo:example-org/example-repo:ref:refs/heads/release-${*}, true",
    "repo:example-org/example-repo:ref:refs/heads/main, false",
  })
  void shouldFindEveryWildcardWithoutPolicyVariables(String text, boolean expected) {
    assertThat(GitHubOidcTrustCheckUtils.containsWildcard(text)).isEqualTo(expected);
  }

  @ParameterizedTest
  @CsvSource({
    "repo:example-org/example-repo:*, true",
    "repo:example-org/example-repo:ref:refs/heads/hotfix-?, true",
    "repo:example-org/example-repo:ref:refs/heads/release-${*}-*, true",
    "repo:example-org/example-repo:ref:refs/heads/main, false",
    "repo:example-org/example-repo:ref:refs/heads/release-${*}, false",
    "repo:example-org/example-repo:ref:refs/heads/release-${?}, false",
    "repo:example-org/example-repo:ref:refs/heads/release-${$}, false",
  })
  void shouldIgnoreIamEscapesWithPolicyVariables(String text, boolean expected) {
    assertThat(GitHubOidcTrustCheckUtils.containsWildcardOutsideIamEscapes(text)).isEqualTo(expected);
  }

  private static Tree yaml(String source) {
    return new YamlParser().parse(source, null).documents().get(0);
  }
}
