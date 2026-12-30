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
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.sonar.iac.common.api.tree.PropertyTree;
import org.sonar.iac.common.api.tree.Tree;
import org.sonar.iac.common.checks.PropertyUtils;
import org.sonar.iac.common.checks.TextUtils;
import org.sonar.iac.common.checks.policy.Policy.Statement;

/**
 * Language-neutral parts of S9475, which reports GitHub Actions OIDC trusts whose subject condition accepts a wildcard.
 */
public final class GitHubOidcTrustCheckUtils {

  public static final String MESSAGE = "Make sure this GitHub Actions trust is restricted to the intended execution contexts.";
  // The key is the issuer without "https://": github.com or GHE.com with an optional enterprise slug, or GitHub Enterprise Server
  public static final Pattern SUBJECT_KEY = Pattern.compile(
    "(token\\.actions\\.(githubusercontent\\.com|[^./:]+\\.ghe\\.com)(/[^/:]+)?|[^/]+/_services/token):sub",
    Pattern.CASE_INSENSITIVE);
  public static final Pattern WILDCARD_OPERATOR = Pattern.compile("StringLike(IfExists)?");
  public static final Pattern EXACT_OPERATOR = Pattern.compile("(ForAnyValue:|ForAllValues:)?StringEquals(IgnoreCase)?(IfExists)?");
  public static final String POLICY_VARIABLES_VERSION = "2012-10-17";

  private static final String ACTION = "sts:AssumeRoleWithWebIdentity";
  // IAM reads the escapes ${*}, ${?} and ${$} as literal characters
  private static final Pattern IAM_ESCAPE = Pattern.compile("\\$\\{[*?$]}");

  private GitHubOidcTrustCheckUtils() {
    // utils class
  }

  /**
   * @param elements gives the elements of a list in the language, or the tree itself when it is not a list
   */
  public static boolean isWebIdentityAllow(Statement statement, Function<Tree, List<Tree>> elements) {
    return statement.effect().filter(effect -> TextUtils.isValue(effect, "Allow").isTrue()).isPresent()
      && statement.principal().filter(principal -> PropertyUtils.has(principal, "Federated").isTrue()).isPresent()
      && statement.action().map(elements).orElse(List.of()).stream().anyMatch(GitHubOidcTrustCheckUtils::isWebIdentityAction);
  }

  public static boolean isWebIdentityAction(Tree action) {
    return TextUtils.matchesValue(action, GitHubOidcTrustCheckUtils::matchesWebIdentityAction).isTrue();
  }

  /**
   * The values of the subject conditions that use a wildcard operator, except for keys that also have an exact condition:
   * condition operators are ANDed, so the exact match restricts that key whatever the wildcard one allows.
   * An exact match on another issuer's key does not restrict this one: with IfExists or ForAllValues, it passes when its key is absent.
   *
   * @param elements gives the elements of a list in the language, or the tree itself when it is not a list
   */
  public static Stream<Tree> wildcardSubjectValues(@Nullable Tree conditions, Function<Tree, List<Tree>> elements) {
    var exactKeys = subjectConditions(conditions, EXACT_OPERATOR).map(GitHubOidcTrustCheckUtils::keyText).toList();
    return subjectConditions(conditions, WILDCARD_OPERATOR)
      .filter(subject -> !isAnyKey(keyText(subject), exactKeys))
      .flatMap(subject -> elements.apply(subject.value()).stream());
  }

  /**
   * Whether a condition key is one of the given keys; IAM compares condition key names ignoring case.
   */
  public static boolean isAnyKey(String key, List<String> keys) {
    return keys.stream().anyMatch(key::equalsIgnoreCase);
  }

  private static Stream<PropertyTree> subjectConditions(@Nullable Tree conditions, Pattern operators) {
    return PropertyUtils.getAll(conditions, operators.asMatchPredicate())
      .flatMap(operator -> PropertyUtils.getAll(operator.value(), SUBJECT_KEY.asMatchPredicate()));
  }

  private static String keyText(PropertyTree property) {
    return TextUtils.getValue(property.key()).orElse("");
  }

  /**
   * Whether an IAM action, which can contain the wildcards {@code *} and {@code ?}, matches the web identity action.
   */
  public static boolean matchesWebIdentityAction(String actionPattern) {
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

  /**
   * For a policy version without policy variables, where IAM reads every {@code *} and {@code ?} as a wildcard.
   *
   * @param iamText text as IAM receives it, after the language's own escapes are resolved
   */
  public static boolean containsWildcard(String iamText) {
    return iamText.contains("*") || iamText.contains("?");
  }

  /**
   * For a policy version with policy variables, where IAM also has escapes for literal wildcards.
   *
   * @param iamText text as IAM receives it, after the language's own escapes are resolved
   */
  public static boolean containsWildcardOutsideIamEscapes(String iamText) {
    return containsWildcard(IAM_ESCAPE.matcher(iamText).replaceAll(""));
  }
}
