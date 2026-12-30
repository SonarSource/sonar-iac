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
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.sonar.check.Rule;
import org.sonar.iac.cloudformation.tree.FunctionCallTree;
import org.sonar.iac.common.api.checks.CheckContext;
import org.sonar.iac.common.api.tree.PropertyTree;
import org.sonar.iac.common.api.tree.Tree;
import org.sonar.iac.common.checks.PropertyUtils;
import org.sonar.iac.common.checks.TextUtils;
import org.sonar.iac.common.checks.policy.Policy;
import org.sonar.iac.common.checks.policy.Policy.Statement;
import org.sonar.iac.common.yaml.tree.ScalarTree;
import org.sonar.iac.common.yaml.tree.SequenceTree;
import org.sonar.iac.common.yaml.tree.YamlTree;

@Rule(key = "S9475")
public class GitHubOidcTrustCheck extends AbstractResourceCheck {

  private static final String MESSAGE = "Make sure this GitHub Actions trust is restricted to the intended execution contexts.";
  private static final String ACTION = "sts:AssumeRoleWithWebIdentity";
  // The key is the issuer without "https://": github.com or GHE.com with an optional enterprise slug, or GitHub Enterprise Server
  private static final Pattern SUBJECT_KEY = Pattern.compile(
    "(token\\.actions\\.(githubusercontent\\.com|[^./:]+\\.ghe\\.com)(/[^/:]+)?|[^/]+/_services/token):sub",
    Pattern.CASE_INSENSITIVE);
  private static final Pattern WILDCARD_OPERATOR = Pattern.compile("StringLike(IfExists)?");
  private static final Pattern EXACT_OPERATOR = Pattern.compile("(ForAnyValue:|ForAllValues:)?StringEquals(IgnoreCase)?(IfExists)?");
  // "${!Literal}" is rendered literally by Fn::Sub, so it is not a variable
  private static final Pattern SUB_VARIABLE = Pattern.compile("\\$\\{(?!!)([^}]*)}");
  // IAM reads the escapes ${*}, ${?} and ${$} as literal characters, and Fn::Sub needs an exclamation mark after the brace to emit them
  private static final Pattern IAM_ESCAPE = Pattern.compile("\\$\\{!?[*?$]}");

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
    boolean policyVariables = policy.version().filter(version -> TextUtils.isValue(version, "2012-10-17").isTrue()).isPresent();
    policy.statement().stream()
      .filter(GitHubOidcTrustCheck::isWebIdentityAllow)
      .forEach(statement -> reportWildcardSubjects(ctx, statement.condition().orElse(null), policyVariables));
  }

  private static boolean isWebIdentityAllow(Statement statement) {
    return statement.effect().filter(effect -> TextUtils.isValue(effect, "Allow").isTrue()).isPresent()
      && statement.principal().filter(principal -> PropertyUtils.has(principal, "Federated").isTrue()).isPresent()
      && statement.action().map(GitHubOidcTrustCheck::elements).orElse(List.of()).stream()
        .anyMatch(action -> TextUtils.matchesValue(action, GitHubOidcTrustCheck::matchesAction).isTrue());
  }

  private static boolean matchesAction(String actionPattern) {
    var regex = new StringBuilder();
    for (char c : actionPattern.toCharArray()) {
      switch (c) {
        case '*' -> regex.append(".*");
        case '?' -> regex.append('.');
        default -> regex.append(Pattern.quote(String.valueOf(c)));
      }
    }
    return Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE).matcher(ACTION).matches();
  }

  private static void reportWildcardSubjects(CheckContext ctx, @Nullable Tree conditions, boolean policyVariables) {
    // Condition operators are ANDed: an exact subject match restricts the statement whatever the wildcard one allows
    if (subjectConditions(conditions, EXACT_OPERATOR).findAny().isPresent()) {
      return;
    }
    subjectConditions(conditions, WILDCARD_OPERATOR)
      .flatMap(subject -> elements(subject.value()).stream())
      .filter(value -> hasWildcardInLiteralText(value, policyVariables))
      .forEach(value -> ctx.reportIssue(value, MESSAGE));
  }

  private static Stream<PropertyTree> subjectConditions(@Nullable Tree conditions, Pattern operators) {
    return PropertyUtils.getAll(conditions, operators.asMatchPredicate())
      .flatMap(operator -> PropertyUtils.getAll(operator.value(), SUBJECT_KEY.asMatchPredicate()));
  }

  /**
   * Only text written literally in the template is known; values coming from parameters or other resources are unknown.
   */
  private static boolean hasWildcardInLiteralText(Tree value, boolean policyVariables) {
    if (value instanceof ScalarTree scalar) {
      return containsWildcard(scalar.value(), policyVariables);
    }
    if (value instanceof FunctionCallTree function) {
      var arguments = function.arguments();
      return switch (function.name()) {
        case "Sub" -> subHasWildcard(arguments, policyVariables);
        case "Join" -> arguments.size() == 2 && joinHasWildcard(arguments.get(0), elements(arguments.get(1)), policyVariables);
        default -> false;
      };
    }
    return false;
  }

  private static boolean joinHasWildcard(Tree delimiter, List<Tree> parts, boolean policyVariables) {
    // The delimiter only ends up in the result between two parts
    return (parts.size() > 1 && hasWildcardInLiteralText(delimiter, policyVariables))
      || parts.stream().anyMatch(part -> hasWildcardInLiteralText(part, policyVariables));
  }

  private static boolean subHasWildcard(List<YamlTree> arguments, boolean policyVariables) {
    if (arguments.isEmpty() || !(arguments.get(0) instanceof ScalarTree template)) {
      return false;
    }
    if (containsWildcard(SUB_VARIABLE.matcher(template.value()).replaceAll(""), policyVariables)) {
      return true;
    }
    YamlTree substitutions = arguments.size() == 2 ? arguments.get(1) : null;
    return SUB_VARIABLE.matcher(template.value()).results()
      .map(variable -> PropertyUtils.valueOrNull(substitutions, variable.group(1)))
      .anyMatch(substitution -> substitution != null && hasWildcardInLiteralText(substitution, policyVariables));
  }

  private static boolean containsWildcard(String text, boolean policyVariables) {
    var literal = policyVariables ? IAM_ESCAPE.matcher(text).replaceAll("") : text;
    return literal.contains("*") || literal.contains("?");
  }

  private static List<Tree> elements(Tree tree) {
    return tree instanceof SequenceTree sequence ? List.copyOf(sequence.elements()) : List.of(tree);
  }
}
