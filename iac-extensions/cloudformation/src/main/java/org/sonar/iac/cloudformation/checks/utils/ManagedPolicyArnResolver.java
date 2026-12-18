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
package org.sonar.iac.cloudformation.checks.utils;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.sonar.iac.cloudformation.tree.FunctionCallTree;
import org.sonar.iac.common.checks.PropertyUtils;
import org.sonar.iac.common.checks.TextUtils;
import org.sonar.iac.common.yaml.tree.MappingTree;
import org.sonar.iac.common.yaml.tree.ScalarTree;
import org.sonar.iac.common.yaml.tree.SequenceTree;
import org.sonar.iac.common.yaml.tree.YamlTree;

public final class ManagedPolicyArnResolver {
  private static final List<String> PARTITIONS = List.of("aws", "aws-cn", "aws-us-gov", "aws-iso", "aws-iso-b", "aws-iso-e", "aws-iso-f", "aws-eusc");
  private static final Pattern VARIABLE = Pattern.compile("\\$\\{([^}]+)}");
  private static final String PARTITION = "AWS::Partition";
  private static final int MAX_DEPTH = 20;
  private static final int MAX_LENGTH = 4096;

  private ManagedPolicyArnResolver() {
  }

  public static boolean isAdministratorAccess(YamlTree tree) {
    // A pseudo parameter is known to be a partition, but its deployment value is unknown.
    // Require a canonical ARN for every supported value, including in nested expressions.
    return PARTITIONS.stream().allMatch(partition -> resolve(tree, partition, 0)
      .filter(ManagedPolicyArnResolver::isCanonicalArn).isPresent());
  }

  private static boolean isCanonicalArn(String value) {
    return PARTITIONS.stream().anyMatch(partition -> value.equals("arn:" + partition + ":iam::aws:policy/AdministratorAccess"));
  }

  private static Optional<String> resolve(YamlTree tree, String partition, int depth) {
    if (depth > MAX_DEPTH) {
      return Optional.empty();
    }
    if (tree instanceof ScalarTree scalar) {
      return Optional.of(scalar.value()).filter(value -> value.length() <= MAX_LENGTH);
    }
    if (tree instanceof FunctionCallTree function) {
      var arguments = function.arguments();
      return switch (function.name()) {
        case "Ref" -> arguments.size() == 1 && TextUtils.getValue(arguments.get(0)).filter(PARTITION::equals).isPresent()
          ? Optional.of(partition)
          : Optional.empty();
        case "Join" -> join(arguments, partition, depth + 1);
        case "Sub" -> substitute(arguments, partition, depth + 1);
        default -> Optional.empty();
      };
    }
    return Optional.empty();
  }

  private static Optional<String> join(List<YamlTree> arguments, String partition, int depth) {
    if (arguments.size() != 2 || !(arguments.get(0) instanceof ScalarTree delimiter) || !(arguments.get(1) instanceof SequenceTree parts)) {
      return Optional.empty();
    }
    var result = new StringBuilder();
    for (int index = 0; index < parts.elements().size(); index++) {
      var value = resolve(parts.elements().get(index), partition, depth);
      if (value.isEmpty()) {
        return Optional.empty();
      }
      if (index > 0) {
        result.append(delimiter.value());
      }
      result.append(value.get());
      if (result.length() > MAX_LENGTH) {
        return Optional.empty();
      }
    }
    return Optional.of(result.toString());
  }

  private static Optional<String> substitute(List<YamlTree> arguments, String partition, int depth) {
    if (arguments.isEmpty() || arguments.size() > 2 || !(arguments.get(0) instanceof ScalarTree template)
      || (arguments.size() == 2 && !(arguments.get(1) instanceof MappingTree))) {
      return Optional.empty();
    }
    var matcher = VARIABLE.matcher(template.value());
    var result = new StringBuilder();
    int end = 0;
    while (matcher.find()) {
      var value = substitutionValue(arguments, matcher.group(1), partition, depth);
      if (value.isEmpty()) {
        return Optional.empty();
      }
      result.append(template.value(), end, matcher.start()).append(value.get());
      end = matcher.end();
      if (result.length() > MAX_LENGTH) {
        return Optional.empty();
      }
    }
    result.append(template.value(), end, template.value().length());
    return Optional.of(result.toString()).filter(value -> value.length() <= MAX_LENGTH);
  }

  private static Optional<String> substitutionValue(List<YamlTree> arguments, String name, String partition, int depth) {
    if (arguments.size() == 2) {
      var explicitValue = PropertyUtils.value(arguments.get(1), name, YamlTree.class);
      if (explicitValue.isPresent()) {
        return resolve(explicitValue.get(), partition, depth);
      }
    }
    return PARTITION.equals(name) ? Optional.of(partition) : Optional.empty();
  }

}
