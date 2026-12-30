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
package org.sonar.iac.common.checks;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.sonar.iac.common.api.tree.Tree;
import org.sonar.iac.common.checks.policy.Policy;

public enum PrivilegeEscalationVector {

  CREATE_POLICY_VERSION("Create Policy Version", List.of("iam:CreatePolicyVersion")),
  SET_DEFAULT_POLICY_VERSION("Set Default Policy Version", List.of("iam:SetDefaultPolicyVersion")),
  CREATE_ACCESS_KEY("Create Access Key", List.of("iam:CreateAccessKey")),
  CREATE_LOGIN_PROFILE("Create Login Profile", List.of("iam:CreateLoginProfile")),
  UPDATE_LOGIN_PROFILE("Update Login Profile", List.of("iam:UpdateLoginProfile")),
  ATTACH_USER_POLICY("Attach User Policy", List.of("iam:AttachUserPolicy")),
  ATTACH_GROUP_POLICY("Attach Group Policy", List.of("iam:AttachGroupPolicy")),
  ATTACH_ROLE_POLICY("Attach Role Policy", List.of("iam:AttachRolePolicy", Actions.STS_ASSUME_ROLE)),
  PUT_USER_POLICY("Put User Policy", List.of("iam:PutUserPolicy")),
  PUT_GROUP_POLICY("Put Group Policy", List.of("iam:PutGroupPolicy")),
  PUT_ROLE_POLICY("Put Role Policy", List.of("iam:PutRolePolicy", Actions.STS_ASSUME_ROLE)),
  ADD_USER_TO_GROUP("Add User to Group", List.of("iam:AddUserToGroup")),
  UPDATE_ASSUME_ROLE_POLICY("Update Assume role Policy", List.of("iam:UpdateAssumeRolePolicy", Actions.STS_ASSUME_ROLE)),
  EC2("EC2", List.of(Actions.IAM_PASS_ROLE, "ec2:RunInstances")),
  LAMBDA_CREATE_AND_INVOKE("Lambda Create and Invoke", List.of(Actions.IAM_PASS_ROLE, Actions.LAMBDA_CREATE_FUNCTION, "lambda:InvokeFunction")),
  LAMBDA_CREATE_AND_ADD_PERMISSION("Lambda Create and Add Permission", List.of(Actions.IAM_PASS_ROLE, Actions.LAMBDA_CREATE_FUNCTION, "lambda" +
    ":AddPermission")),
  LAMBDA_TRIGGERED_WITH_AN_EXTERNAL_EVENT("Lambda triggered with an external event", List.of(Actions.IAM_PASS_ROLE, Actions.LAMBDA_CREATE_FUNCTION,
    "lambda:CreateEventSourceMapping")),
  CLOUD_FORMATION("CloudFormation", List.of(Actions.IAM_PASS_ROLE, "cloudformation:CreateStack")),
  DATA_PIPELINE("Data Pipeline", List.of(Actions.IAM_PASS_ROLE, "datapipeline:CreatePipeline", "datapipeline:PutPipelineDefinition")),
  GLUE_DEVELOPMENT_ENDPOINT("Glue Development Endpoint", List.of(Actions.IAM_PASS_ROLE, "glue:CreateDevEndpoint")),
  UPDATE_GLUE_DEV_ENDPOINT("Update Glue Dev Endpoint", List.of("glue:UpdateDevEndpoint")),
  UPDATE_LAMBDA_CODE("Update Lambda code", List.of("lambda:UpdateFunctionCode"));

  private static final Pattern RESOURCE_NAME_PATTERN = Pattern.compile("arn:[^:]*:[^:]*:[^:]*:[^:]*:(role|user|group)/\\*");

  private final List<Permission.SimplePermission> permissions;
  private final String name;

  private static final class Actions {
    private static final String STS_ASSUME_ROLE = "sts:AssumeRole";
    private static final String IAM_PASS_ROLE = "iam:PassRole";
    private static final String LAMBDA_CREATE_FUNCTION = "lambda:CreateFunction";

    private Actions() {
    }
  }

  PrivilegeEscalationVector(String name, List<String> permissions) {
    this.name = name;
    this.permissions = permissions.stream().map(Permission.SimplePermission::new).toList();
  }

  public String getName() {
    return name;
  }

  public boolean isSubsetOf(Collection<Permission> actionPermissions) {
    return permissions.stream().allMatch(p -> actionPermissions.stream().anyMatch(p::isCoveredBy));
  }

  public List<Permission.SimplePermission> getPermissions() {
    return permissions;
  }

  public static boolean actionEnablesVector(PrivilegeEscalationVector vector, String value) {
    Permission permission = Permission.of(value);
    return vector.getPermissions().stream().anyMatch(p -> p.isCoveredBy(permission));
  }

  public static Optional<PrivilegeEscalationVector> getStatementEscalationVector(Policy.Statement statement, List<Tree> actionTrees) {
    if (statement.effect().filter(PrivilegeEscalationVector::isAllowEffect).isPresent()
      && statement.resource().filter(PrivilegeEscalationVector::isSensitiveResource).isPresent()
      && statement.condition().isEmpty()
      && statement.principal().isEmpty()
      && statement.action().isPresent()) {
      return getActionEscalationVector(actionTrees);
    }
    return Optional.empty();
  }

  static Optional<PrivilegeEscalationVector> getActionEscalationVector(List<Tree> actionTrees) {
    Set<Permission> actionPermissions = actionTrees.stream()
      .map(TextUtils::getValue)
      .flatMap(Optional::stream)
      .map(Permission::of)
      .collect(Collectors.toSet());

    return Stream.of(values())
      .filter(vector -> vector.isSubsetOf(actionPermissions))
      .findFirst();
  }

  private static boolean isAllowEffect(Tree effect) {
    return TextUtils.isValue(effect, "Allow").isTrue();
  }

  private static boolean isSensitiveResource(Tree resource) {
    return TextUtils.matchesValue(resource, rsc -> rsc.equals("*")
      || RESOURCE_NAME_PATTERN.matcher(rsc).matches()).isTrue();
  }

  public abstract static class Permission {

    protected final String permissionName;

    protected Permission(String permissionName) {
      this.permissionName = permissionName;
    }

    public static Permission of(String permissionName) {
      return permissionName.endsWith("*") ? new Permission.WildCardPermission(permissionName) : new Permission.SimplePermission(permissionName);
    }

    public static class SimplePermission extends Permission {

      protected SimplePermission(String permissionName) {
        super(permissionName);
      }

      public boolean isCoveredBy(Permission other) {
        if (other instanceof WildCardPermission) {
          return (permissionName.substring(0, permissionName.indexOf(':') + 1) + "*").equals(other.permissionName);
        }
        return this.permissionName.equals(other.permissionName);
      }
    }

    static class WildCardPermission extends Permission {

      protected WildCardPermission(String permissionName) {
        super(permissionName);
      }
    }
  }
}
