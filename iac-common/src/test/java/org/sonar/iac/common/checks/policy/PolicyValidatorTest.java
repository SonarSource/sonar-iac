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
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.sonar.iac.common.api.tree.TextTree;
import org.sonar.iac.common.api.tree.Tree;

import static org.assertj.core.api.Assertions.assertThat;
import static org.sonar.iac.common.checks.CommonTestUtils.TestAttributeTree.attribute;
import static org.sonar.iac.common.checks.CommonTestUtils.TestIterable.list;
import static org.sonar.iac.common.checks.CommonTestUtils.TestPropertiesTree.properties;
import static org.sonar.iac.common.checks.CommonTestUtils.TestTextTree.text;
import static org.sonar.iac.common.checks.CommonTestUtils.TestTree.tree;

class PolicyValidatorTest {

  final Tree positiveTree = text("value");
  final Tree negativeTree = text("not_value");
  final Predicate<Tree> testPredicate = tree -> tree instanceof TextTree && ((TextTree) tree).value().equals("value");

  @Test
  void exploreTestSingleTree() {
    assertThat(PolicyValidator.explore(testPredicate, positiveTree)).isPresent().get().isEqualTo(positiveTree);
    assertThat(PolicyValidator.explore(testPredicate, negativeTree)).isEmpty();
    assertThat(PolicyValidator.explore(testPredicate, tree())).isEmpty();
  }

  @Test
  void exploreTestListElement() {
    assertThat(PolicyValidator.explore(testPredicate, list(positiveTree))).isPresent().get().isEqualTo(positiveTree);
    assertThat(PolicyValidator.explore(testPredicate, list(negativeTree, positiveTree))).isPresent().get().isEqualTo(positiveTree);
    assertThat(PolicyValidator.explore(testPredicate, list(negativeTree))).isEmpty();
  }

  @Test
  void findInsecureResource() {
    assertThat(PolicyValidator.findInsecureResource(text("*"))).isPresent();
    assertThat(PolicyValidator.findInsecureResource(list(text("*")))).isPresent();
    assertThat(PolicyValidator.findInsecureResource(list(text("FooBar"), text("*")))).isPresent();
    assertThat(PolicyValidator.findInsecureResource(text("FooBar"))).isEmpty();
    assertThat(PolicyValidator.findInsecureResource(tree())).isEmpty();
    assertThat(PolicyValidator.findInsecureResource(null)).isEmpty();
  }

  @Test
  void findResourceAccessAction() {
    assertThat(PolicyValidator.findResourceAccessAction(text("sns:Publish"))).isPresent();
    assertThat(PolicyValidator.findResourceAccessAction(text("foo:bar"))).isEmpty();
    assertThat(PolicyValidator.findResourceAccessAction(list(text("foo:bar"), text("sns:Publish")))).isPresent();
  }

  @Test
  void findInsecureStatements() {
    List<Tree> statements = List.of(
      properties(attribute("Action", "sns:Publish"), attribute("Resource", "*"), attribute("Effect", "Allow")),
      properties(attribute("Action", "sns:Publish"), attribute("NotResource", "*"), attribute("Effect", "Deny")),
      properties(attribute("Action", "foo:bar"), attribute("Resource", "*"), attribute("Effect", "Allow")),
      properties(attribute("Action", "sns:Publish"), attribute("Effect", "Allow")),
      properties(attribute("Action", "sns:Publish"), attribute("Resource", "*")),
      properties(attribute("Action", "sns:Publish"), attribute("NotResource", "*")));

    Policy policy = new Policy(null, null, statements.stream().map(Policy.Statement::new).toList());
    assertThat(PolicyValidator.findInsecureStatements(policy)).hasSize(2);
  }
}
