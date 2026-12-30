data "aws_iam_openid_connect_provider" "github" {
  url = "https://token.actions.githubusercontent.com"
}

data "aws_iam_policy_document" "repository_wide_wildcard" {
  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]

    principals {
      type        = "Federated"
      identifiers = [data.aws_iam_openid_connect_provider.github.arn]
    }

    condition {
      test     = "StringEquals"
      variable = "token.actions.githubusercontent.com:aud"
      values   = ["sts.amazonaws.com"]
    }

    condition {
      test     = "StringLike"
      variable = "token.actions.githubusercontent.com:sub"
      values   = ["repo:example-org/example-repo:*"] # Noncompliant {{Make sure this GitHub Actions trust is restricted to the intended execution contexts.}}
#                 ^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^
    }
  }
}

data "aws_iam_policy_document" "explicit_allow_if_exists" {
  statement {
    effect  = "Allow"
    actions = ["sts:AssumeRoleWithWebIdentity"]
    principals {
      type        = "Federated"
      identifiers = [data.aws_iam_openid_connect_provider.github.arn]
    }
    condition {
      test     = "StringLikeIfExists"
      variable = "token.actions.githubusercontent.com:sub"
      values   = ["repo:example-org/example-repo:*"] # Noncompliant
    }
  }
}

data "aws_iam_policy_document" "several_values" {
  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]
    principals {
      type        = "Federated"
      identifiers = [data.aws_iam_openid_connect_provider.github.arn]
    }
    condition {
      test     = "StringLike"
      variable = "token.actions.githubusercontent.com:sub"
      values = [
        "repo:example-org/example-repo:ref:refs/heads/main",
        "repo:example-org/example-repo:ref:refs/tags/v*", # Noncompliant
        "repo:example-org/example-repo:ref:refs/heads/hotfix-?", # Noncompliant
        "repo:${var.github_org}/example-repo:environment:*", # Noncompliant
#       ^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^
        "repo:${var.github_org}/${var.repository}:ref:refs/heads/main",
        "${var.subject}",
        "repo:example-org/example-repo:%{if var.any_context}*%{else}ref:refs/heads/main%{endif}",
      ]
    }
  }
}

data "aws_iam_policy_document" "wildcard_action_and_enterprise_key" {
  statement {
    actions = ["sts:AssumeRoleWith*"]
    principals {
      type        = "Federated"
      identifiers = [data.aws_iam_openid_connect_provider.github.arn]
    }
    condition {
      test     = "StringLike"
      variable = "token.actions.githubusercontent.com/example-enterprise:sub"
      values   = ["repo:example-org/*"] # Noncompliant
    }
  }
}

data "aws_iam_policy_document" "broad_statement_next_to_restricted_one" {
  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]
    principals {
      type        = "Federated"
      identifiers = [data.aws_iam_openid_connect_provider.github.arn]
    }
    condition {
      test     = "StringEquals"
      variable = "token.actions.githubusercontent.com:sub"
      values   = ["repo:example-org/example-repo:ref:refs/heads/main"]
    }
  }
  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]
    principals {
      type        = "Federated"
      identifiers = [data.aws_iam_openid_connect_provider.github.arn]
    }
    condition {
      test     = "StringLike"
      variable = "token.actions.githubusercontent.com:sub"
      values   = ["repo:example-org/other-repo:*"] # Noncompliant
    }
  }
}

data "aws_iam_policy_document" "escapes_without_policy_variables" {
  version = "2008-10-17"
  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]
    principals {
      type        = "Federated"
      identifiers = [data.aws_iam_openid_connect_provider.github.arn]
    }
    condition {
      test     = "StringLike"
      variable = "token.actions.githubusercontent.com:sub"
      values = [
        "repo:example-org/example-repo:ref:refs/heads/release-&{*}", # Noncompliant
        "repo:example-org/example-repo:ref:refs/heads/release-$${?}", # Noncompliant
      ]
    }
  }
}

data "aws_iam_policy_document" "escapes_with_policy_variables" {
  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]
    principals {
      type        = "Federated"
      identifiers = [data.aws_iam_openid_connect_provider.github.arn]
    }
    condition {
      test     = "StringLike"
      variable = "token.actions.githubusercontent.com:sub"
      values = [
        "repo:example-org/example-repo:ref:refs/heads/release-&{*}",
        "repo:example-org/example-repo:ref:refs/heads/release-&{?}",
        "repo:example-org/example-repo:ref:refs/heads/release-$${*}",
        "repo:example-org/example-repo:ref:refs/heads/release-$${$}",
      ]
    }
  }
}

data "aws_iam_policy_document" "exact_branch" {
  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]
    principals {
      type        = "Federated"
      identifiers = [data.aws_iam_openid_connect_provider.github.arn]
    }
    condition {
      test     = "StringEquals"
      variable = "token.actions.githubusercontent.com:sub"
      values   = ["repo:example-org/example-repo:ref:refs/heads/release"]
    }
  }
}

data "aws_iam_policy_document" "exact_subject_and_wildcard_in_same_statement" {
  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]
    principals {
      type        = "Federated"
      identifiers = [data.aws_iam_openid_connect_provider.github.arn]
    }
    condition {
      test     = "StringLike"
      variable = "token.actions.githubusercontent.com:sub"
      values   = ["repo:example-org/example-repo:*"]
    }
    condition {
      test     = "StringEquals"
      variable = "token.actions.githubusercontent.com:sub"
      values   = ["repo:example-org/example-repo:environment:release"]
    }
  }
}

# A github.com token has no key of another issuer, so the IfExists condition passes and only the wildcard applies
data "aws_iam_policy_document" "exact_subject_on_another_issuer_key" {
  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]
    principals {
      type        = "Federated"
      identifiers = [data.aws_iam_openid_connect_provider.github.arn]
    }
    condition {
      test     = "StringLike"
      variable = "token.actions.githubusercontent.com:sub"
      values   = ["repo:example-org/example-repo:*"] # Noncompliant
    }
    condition {
      test     = "StringEqualsIfExists"
      variable = "ghes.example.com/_services/token:sub"
      values   = ["repo:example-org/example-repo:ref:refs/heads/release"]
    }
  }
}

data "aws_iam_policy_document" "exact_subject_on_same_key_in_other_case" {
  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]
    principals {
      type        = "Federated"
      identifiers = [data.aws_iam_openid_connect_provider.github.arn]
    }
    condition {
      test     = "StringLike"
      variable = "token.actions.githubusercontent.com:sub"
      values   = ["repo:example-org/example-repo:*"]
    }
    condition {
      test     = "StringEqualsIfExists"
      variable = "Token.Actions.GitHubUserContent.com:sub"
      values   = ["repo:example-org/example-repo:ref:refs/heads/release"]
    }
  }
}

data "aws_iam_policy_document" "literal_wildcard_under_exact_operator" {
  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]
    principals {
      type        = "Federated"
      identifiers = [data.aws_iam_openid_connect_provider.github.arn]
    }
    condition {
      test     = "StringEquals"
      variable = "token.actions.githubusercontent.com:sub"
      values   = ["repo:example-org/example-repo:*"]
    }
  }
}

data "aws_iam_policy_document" "unresolved_values" {
  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]
    principals {
      type        = "Federated"
      identifiers = [data.aws_iam_openid_connect_provider.github.arn]
    }
    condition {
      test     = "StringLike"
      variable = "token.actions.githubusercontent.com:sub"
      values   = var.subjects
    }
    condition {
      test     = var.operator
      variable = "token.actions.githubusercontent.com:sub"
      values   = ["repo:example-org/example-repo:*"]
    }
  }
}

data "aws_iam_policy_document" "dynamic_condition" {
  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]
    principals {
      type        = "Federated"
      identifiers = [data.aws_iam_openid_connect_provider.github.arn]
    }
    condition {
      test     = "StringLike"
      variable = "token.actions.githubusercontent.com:sub"
      values   = ["repo:example-org/example-repo:*"]
    }
    dynamic "condition" {
      for_each = var.extra_conditions
      content {
        test     = condition.value.test
        variable = condition.value.variable
        values   = condition.value.values
      }
    }
  }
}

data "aws_iam_policy_document" "not_a_github_trust" {
  statement {
    effect  = "Deny"
    actions = ["sts:AssumeRoleWithWebIdentity"]
    principals {
      type        = "Federated"
      identifiers = [data.aws_iam_openid_connect_provider.github.arn]
    }
    condition {
      test     = "StringLike"
      variable = "token.actions.githubusercontent.com:sub"
      values   = ["repo:example-org/example-repo:*"]
    }
  }
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Federated"
      identifiers = [data.aws_iam_openid_connect_provider.github.arn]
    }
    condition {
      test     = "StringLike"
      variable = "token.actions.githubusercontent.com:sub"
      values   = ["repo:example-org/example-repo:*"]
    }
  }
  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]
    principals {
      type        = "Service"
      identifiers = ["ec2.amazonaws.com"]
    }
    condition {
      test     = "StringLike"
      variable = "token.actions.githubusercontent.com:sub"
      values   = ["repo:example-org/example-repo:*"]
    }
  }
  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]
    principals {
      type        = "Federated"
      identifiers = [data.aws_iam_openid_connect_provider.github.arn]
    }
    condition {
      test     = "StringNotLike"
      variable = "token.actions.githubusercontent.com:sub"
      values   = ["repo:example-org/example-repo:*"]
    }
    condition {
      test     = "StringLike"
      variable = "token.actions.githubusercontent.com.example.com:sub"
      values   = ["repo:example-org/example-repo:*"]
    }
    condition {
      test     = "StringLike"
      variable = "token.actions.githubusercontent.com:aud"
      values   = ["sts.*"]
    }
  }
  statement {
    principals {
      type        = "Federated"
      identifiers = [data.aws_iam_openid_connect_provider.github.arn]
    }
    condition {
      test     = "StringLike"
      variable = "token.actions.githubusercontent.com:sub"
      values   = ["repo:example-org/example-repo:*"]
    }
  }
}

resource "aws_iam_role" "deployment" {
  name               = "deployment"
  assume_role_policy = data.aws_iam_policy_document.repository_wide_wildcard.json
}

resource "aws_iam_policy_document" "not_a_data_source" {
  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]
    principals {
      type        = "Federated"
      identifiers = ["example"]
    }
    condition {
      test     = "StringLike"
      variable = "token.actions.githubusercontent.com:sub"
      values   = ["repo:example-org/example-repo:*"]
    }
  }
}

data "aws_iam_policy_document" "for_expression" {
  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]
    principals {
      type        = "Federated"
      identifiers = [data.aws_iam_openid_connect_provider.github.arn]
    }
    condition {
      test     = "StringLike"
      variable = "token.actions.githubusercontent.com:sub"
      values   = [for repo in var.repositories : "repo:example-org/${repo}:*"] # Noncompliant
#                                                ^^^^^^^^^^^^^^^^^^^^^^^^^^^^
    }
  }
  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]
    principals {
      type        = "Federated"
      identifiers = [data.aws_iam_openid_connect_provider.github.arn]
    }
    condition {
      test     = "StringLike"
      variable = "token.actions.githubusercontent.com:sub"
      values   = [for repo in var.repositories : "repo:example-org/${repo}:ref:refs/heads/main"]
    }
    condition {
      test     = "StringLike"
      variable = "token.actions.githubusercontent.com:sub"
      values   = [for subject in var.subjects : subject if subject != ""]
    }
  }
}
