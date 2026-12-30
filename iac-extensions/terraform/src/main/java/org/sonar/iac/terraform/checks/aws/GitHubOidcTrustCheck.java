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

import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.sonar.check.Rule;
import org.sonar.iac.common.api.checks.CheckContext;
import org.sonar.iac.common.api.checks.IacCheck;
import org.sonar.iac.common.api.checks.InitContext;
import org.sonar.iac.common.api.tree.Tree;
import org.sonar.iac.common.checks.PropertyUtils;
import org.sonar.iac.common.checks.TextUtils;
import org.sonar.iac.common.checks.policy.GitHubOidcTrustCheckUtils;
import org.sonar.iac.common.checks.policy.Policy.Statement;
import org.sonar.iac.terraform.api.tree.BlockTree;
import org.sonar.iac.terraform.api.tree.ForTupleTree;
import org.sonar.iac.terraform.api.tree.FunctionCallTree;
import org.sonar.iac.terraform.api.tree.HeredocLiteralTree;
import org.sonar.iac.terraform.api.tree.LiteralExprTree;
import org.sonar.iac.terraform.api.tree.TemplateExpressionTree;
import org.sonar.iac.terraform.api.tree.TupleTree;
import org.sonar.iac.terraform.checks.AbstractNewResourceCheck;
import org.sonar.iac.terraform.checks.AbstractResourceCheck;

import static org.sonar.iac.common.checks.policy.GitHubOidcTrustCheckUtils.EXACT_OPERATOR;
import static org.sonar.iac.common.checks.policy.GitHubOidcTrustCheckUtils.MESSAGE;
import static org.sonar.iac.common.checks.policy.GitHubOidcTrustCheckUtils.POLICY_VARIABLES_VERSION;
import static org.sonar.iac.common.checks.policy.GitHubOidcTrustCheckUtils.SUBJECT_KEY;
import static org.sonar.iac.common.checks.policy.GitHubOidcTrustCheckUtils.WILDCARD_OPERATOR;

/**
 * Checks the trust policy of {@code aws_iam_role} when it is written inline, and every {@code aws_iam_policy_document},
 * which is where a role referencing a policy document gets its subject conditions from.
 */
@Rule(key = "S9475")
public class GitHubOidcTrustCheck implements IacCheck {

  // A heredoc is a template, but its JSON body is parsed as plain text, so its interpolations and directives are still in the strings
  private static final Pattern HEREDOC_INTERPOLATION = Pattern.compile("(?<!\\$)\\$\\{[^}]*}");
  private static final Pattern HEREDOC_DIRECTIVE = Pattern.compile("(?<!%)%\\{");

  // Terraform renders "$${" as a literal "${"
  private static final Function<String, Optional<String>> HCL_STRING = text -> Optional.of(text.replace("$${", "${"));
  // aws_iam_policy_document also turns "&{" into the "${" of an IAM policy variable
  private static final Function<String, Optional<String>> POLICY_DOCUMENT_STRING = text -> Optional.of(text.replace("$${", "${").replace("&{", "${"));
  // Text produced by a directive is unknown
  private static final Function<String, Optional<String>> HEREDOC_STRING = text -> HEREDOC_DIRECTIVE.matcher(text).find()
    ? Optional.empty()
    : Optional.of(HEREDOC_INTERPOLATION.matcher(text).replaceAll("").replace("$${", "${"));

  @Override
  public void initialize(InitContext init) {
    init.register(BlockTree.class, (ctx, block) -> {
      if (AbstractResourceCheck.isResource(block, "aws_iam_role")) {
        checkRole(ctx, block);
      } else if (AbstractNewResourceCheck.isDataOfType(block, "aws_iam_policy_document")) {
        checkPolicyDocument(ctx, block);
      }
    });
  }

  /**
   * A trust policy given as a reference, such as {@code data.aws_iam_policy_document.trust.json}, is checked where it is declared.
   */
  private static void checkRole(CheckContext ctx, BlockTree role) {
    var document = PropertyUtils.valueOrNull(role, "assume_role_policy");
    if (document instanceof FunctionCallTree function && "jsonencode".equals(function.name().value()) && function.arguments().trees().size() == 1) {
      checkJsonPolicy(ctx, function.arguments().trees().get(0), HCL_STRING);
    } else if (document instanceof HeredocLiteralTree heredoc) {
      checkJsonPolicy(ctx, heredoc.content(), HEREDOC_STRING);
    }
  }

  private static void checkJsonPolicy(CheckContext ctx, Tree document, Function<String, Optional<String>> toIamText) {
    // Policy variables, and so the IAM escapes, only exist from this policy language version on
    boolean policyVariables = PropertyUtils.value(document, "Version").filter(version -> TextUtils.isValue(version, POLICY_VARIABLES_VERSION).isTrue()).isPresent();
    Predicate<Tree> hasWildcard = value -> hasWildcardInLiteralText(value, toIamText, wildcardTest(policyVariables));
    // A single statement object is allowed as well as a list
    PropertyUtils.value(document, "Statement").map(GitHubOidcTrustCheck::elements).orElse(List.of()).stream()
      .map(Statement::new)
      .filter(statement -> GitHubOidcTrustCheckUtils.isWebIdentityAllow(statement, GitHubOidcTrustCheck::elements))
      .flatMap(statement -> GitHubOidcTrustCheckUtils.wildcardSubjectValues(statement.condition().orElse(null), GitHubOidcTrustCheck::elements))
      .filter(hasWildcard)
      .forEach(value -> ctx.reportIssue(value, MESSAGE));
  }

  private static void checkPolicyDocument(CheckContext ctx, BlockTree document) {
    // The data source writes the version that has policy variables unless told otherwise
    boolean policyVariables = PropertyUtils.value(document, "version").map(version -> TextUtils.isValue(version, POLICY_VARIABLES_VERSION).isTrue()).orElse(true);
    Predicate<Tree> hasWildcard = value -> hasWildcardInLiteralText(value, POLICY_DOCUMENT_STRING, wildcardTest(policyVariables));
    PropertyUtils.getAll(document, "statement", BlockTree.class).stream()
      .filter(GitHubOidcTrustCheck::isWebIdentityAllow)
      .forEach(statement -> reportWildcardSubjects(ctx, PropertyUtils.getAll(statement, "condition", BlockTree.class), hasWildcard));
  }

  private static boolean isWebIdentityAllow(BlockTree statement) {
    // Dynamic blocks can add conditions that restrict the subject
    return PropertyUtils.getAll(statement, BlockTree.class).stream().noneMatch(BlockTree::isDynamic)
      && PropertyUtils.value(statement, "effect").map(effect -> TextUtils.isValue(effect, "Allow").isTrue()).orElse(true)
      && PropertyUtils.getAll(statement, "principals", BlockTree.class).stream().anyMatch(principals -> PropertyUtils.hasValueEqual(principals, "type", "Federated"))
      && PropertyUtils.value(statement, "actions").map(GitHubOidcTrustCheck::elements).orElse(List.of()).stream().anyMatch(GitHubOidcTrustCheckUtils::isWebIdentityAction);
  }

  private static void reportWildcardSubjects(CheckContext ctx, List<BlockTree> conditions, Predicate<Tree> hasWildcard) {
    // Condition blocks are ANDed: an exact match restricts its key whatever the wildcard one allows, but not another issuer's key
    var exactKeys = conditions.stream()
      .filter(condition -> isSubjectCondition(condition, EXACT_OPERATOR))
      .map(GitHubOidcTrustCheck::variable)
      .toList();
    conditions.stream()
      .filter(condition -> isSubjectCondition(condition, WILDCARD_OPERATOR) && !GitHubOidcTrustCheckUtils.isAnyKey(variable(condition), exactKeys))
      .flatMap(condition -> PropertyUtils.value(condition, "values").map(GitHubOidcTrustCheck::elements).orElse(List.of()).stream())
      .filter(hasWildcard)
      .forEach(value -> ctx.reportIssue(value, MESSAGE));
  }

  private static boolean isSubjectCondition(BlockTree condition, Pattern operators) {
    return TextUtils.matchesValue(PropertyUtils.valueOrNull(condition, "test"), operators.asMatchPredicate()).isTrue()
      && TextUtils.matchesValue(PropertyUtils.valueOrNull(condition, "variable"), SUBJECT_KEY.asMatchPredicate()).isTrue();
  }

  private static String variable(BlockTree condition) {
    return TextUtils.getValue(PropertyUtils.valueOrNull(condition, "variable")).orElse("");
  }

  /**
   * Only text written literally in the configuration is known; interpolations and directives are unknown.
   */
  private static boolean hasWildcardInLiteralText(Tree value, Function<String, Optional<String>> toIamText, Predicate<String> containsWildcard) {
    var literalParts = value instanceof TemplateExpressionTree template ? List.<Tree>copyOf(template.parts()) : List.of(value);
    return literalParts.stream()
      .filter(LiteralExprTree.class::isInstance)
      .map(part -> toIamText.apply(((LiteralExprTree) part).value()))
      .flatMap(Optional::stream)
      .anyMatch(containsWildcard);
  }

  private static Predicate<String> wildcardTest(boolean policyVariables) {
    return policyVariables ? GitHubOidcTrustCheckUtils::containsWildcardOutsideIamEscapes : GitHubOidcTrustCheckUtils::containsWildcard;
  }

  private static List<Tree> elements(Tree tree) {
    if (tree instanceof TupleTree tuple) {
      return List.copyOf(tuple.elements().trees());
    }
    // Every element a for expression produces is built by its body, so the body holds the literal text of each one
    return List.of(tree instanceof ForTupleTree forTuple ? forTuple.expression() : tree);
  }
}
