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

import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.sonar.check.Rule;
import org.sonar.iac.cloudformation.tree.FunctionCallTree;
import org.sonar.iac.common.api.checks.CheckContext;
import org.sonar.iac.common.api.tree.Tree;
import org.sonar.iac.common.checks.PropertyUtils;
import org.sonar.iac.common.checks.TextUtils;
import org.sonar.iac.common.checks.policy.GitHubOidcTrustCheckUtils;
import org.sonar.iac.common.checks.policy.Policy;
import org.sonar.iac.common.checks.policy.Policy.Statement;
import org.sonar.iac.common.yaml.tree.ScalarTree;
import org.sonar.iac.common.yaml.tree.SequenceTree;
import org.sonar.iac.common.yaml.tree.YamlTree;

import static org.sonar.iac.common.checks.policy.GitHubOidcTrustCheckUtils.MESSAGE;
import static org.sonar.iac.common.checks.policy.GitHubOidcTrustCheckUtils.POLICY_VARIABLES_VERSION;
import static org.sonar.iac.common.checks.policy.GitHubOidcTrustCheckUtils.isWebIdentityAllow;
import static org.sonar.iac.common.checks.policy.GitHubOidcTrustCheckUtils.wildcardSubjectValues;

@Rule(key = "S9475")
public class GitHubOidcTrustCheck extends AbstractResourceCheck {

  // "${!Literal}" is rendered literally by Fn::Sub, so it is not a variable
  private static final Pattern SUB_VARIABLE = Pattern.compile("\\$\\{(?!!)([^}]*)}");

  @Override
  protected void checkResource(CheckContext ctx, Resource resource) {
    if (!resource.isType("AWS::IAM::Role")) {
      return;
    }
    PropertyUtils.value(resource.properties(), "AssumeRolePolicyDocument")
      .map(GitHubOidcTrustCheck::trustPolicy)
      .ifPresent(policy -> checkTrustPolicy(ctx, policy));
  }

  /**
   * Unlike {@code PolicyUtils}, this also accepts a single statement object, which IAM allows.
   */
  private static Policy trustPolicy(Tree document) {
    var statements = PropertyUtils.value(document, "Statement")
      .map(GitHubOidcTrustCheck::elements)
      .orElse(List.of())
      .stream()
      .map(Statement::new)
      .toList();
    return new Policy(PropertyUtils.valueOrNull(document, "Version"), PropertyUtils.valueOrNull(document, "Id"), statements);
  }

  private static void checkTrustPolicy(CheckContext ctx, Policy policy) {
    // Policy variables, and so the IAM escapes, only exist from this policy language version on
    Predicate<String> containsWildcard = policy.version().filter(version -> TextUtils.isValue(version, POLICY_VARIABLES_VERSION).isTrue()).isPresent()
      ? GitHubOidcTrustCheckUtils::containsWildcardOutsideIamEscapes
      : GitHubOidcTrustCheckUtils::containsWildcard;
    policy.statement().stream()
      .filter(statement -> isWebIdentityAllow(statement, GitHubOidcTrustCheck::elements))
      .flatMap(statement -> wildcardSubjectValues(statement.condition().orElse(null), GitHubOidcTrustCheck::elements))
      .filter(value -> hasWildcardInLiteralText(value, containsWildcard))
      .forEach(value -> ctx.reportIssue(value, MESSAGE));
  }

  /**
   * Only text written literally in the template is known; values coming from parameters or other resources are unknown.
   */
  private static boolean hasWildcardInLiteralText(Tree value, Predicate<String> containsWildcard) {
    if (value instanceof ScalarTree scalar) {
      return containsWildcard.test(scalar.value());
    }
    if (value instanceof FunctionCallTree function) {
      var arguments = function.arguments();
      return switch (function.name()) {
        case "Sub" -> subHasWildcard(arguments, containsWildcard);
        case "Join" -> arguments.size() == 2 && joinHasWildcard(arguments.get(0), elements(arguments.get(1)), containsWildcard);
        default -> false;
      };
    }
    return false;
  }

  private static boolean joinHasWildcard(Tree delimiter, List<Tree> parts, Predicate<String> containsWildcard) {
    // The delimiter only ends up in the result between two parts
    return (parts.size() > 1 && hasWildcardInLiteralText(delimiter, containsWildcard))
      || parts.stream().anyMatch(part -> hasWildcardInLiteralText(part, containsWildcard));
  }

  private static boolean subHasWildcard(List<YamlTree> arguments, Predicate<String> containsWildcard) {
    if (arguments.isEmpty() || !(arguments.get(0) instanceof ScalarTree template)) {
      return false;
    }
    // Fn::Sub renders "${!" as "${", which is how it emits the IAM escapes
    if (containsWildcard.test(SUB_VARIABLE.matcher(template.value()).replaceAll("").replace("${!", "${"))) {
      return true;
    }
    YamlTree substitutions = arguments.size() == 2 ? arguments.get(1) : null;
    return SUB_VARIABLE.matcher(template.value()).results()
      .map(variable -> PropertyUtils.valueOrNull(substitutions, variable.group(1)))
      .anyMatch(substitution -> substitution != null && hasWildcardInLiteralText(substitution, containsWildcard));
  }

  private static List<Tree> elements(Tree tree) {
    return tree instanceof SequenceTree sequence ? List.copyOf(sequence.elements()) : List.of(tree);
  }
}
