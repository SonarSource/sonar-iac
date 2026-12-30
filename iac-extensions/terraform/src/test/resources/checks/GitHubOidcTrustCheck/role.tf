resource "aws_iam_role" "jsonencode_repository_wide_wildcard" {
  name = "deployment"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { Federated = aws_iam_openid_connect_provider.github.arn }
      Action    = "sts:AssumeRoleWithWebIdentity"
      Condition = {
        StringEquals = { "token.actions.githubusercontent.com:aud" = "sts.amazonaws.com" }
        StringLike   = { "token.actions.githubusercontent.com:sub" = "repo:example-org/example-repo:*" } # Noncompliant {{Make sure this GitHub Actions trust is restricted to the intended execution contexts.}}
#                                                                    ^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^
      }
    }]
  })
}

resource "aws_iam_role" "jsonencode_single_statement_and_list" {
  name = "deployment"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = {
      Effect    = "Allow"
      Principal = { "Federated" = aws_iam_openid_connect_provider.github.arn }
      Action    = ["sts:AssumeRoleWithWebIdentity"]
      Condition = {
        "StringLike" = {
          "token.actions.githubusercontent.com:sub" = [
            "repo:example-org/example-repo:ref:refs/heads/main",
            "repo:${var.github_org}/example-repo:ref:refs/tags/*", # Noncompliant
            "repo:example-org/example-repo:ref:refs/heads/release-$${*}",
            "${var.subject}",
          ]
        }
      }
    }
  })
}

resource "aws_iam_role" "jsonencode_escape_without_version" {
  name = "deployment"
  assume_role_policy = jsonencode({
    Statement = [{
      Effect    = "Allow"
      Principal = { Federated = aws_iam_openid_connect_provider.github.arn }
      Action    = "sts:AssumeRoleWithWebIdentity"
      Condition = {
        StringLike = {
          "token.actions.githubusercontent.com:sub" = [
            "repo:example-org/example-repo:ref:refs/heads/release-$${*}", # Noncompliant
            # The data source notation is not an escape here
            "repo:example-org/example-repo:ref:refs/heads/release-&{*}", # Noncompliant
          ]
        }
      }
    }]
  })
}

resource "aws_iam_role" "jsonencode_exact_subject" {
  name = "deployment"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { Federated = aws_iam_openid_connect_provider.github.arn }
      Action    = "sts:AssumeRoleWithWebIdentity"
      Condition = {
        StringEquals = { "token.actions.githubusercontent.com:sub" = "repo:example-org/example-repo:ref:refs/heads/main" }
        StringLike   = { "token.actions.githubusercontent.com:sub" = "repo:example-org/example-repo:*" }
      }
    }]
  })
}

resource "aws_iam_role" "not_a_github_trust" {
  name = "deployment"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Effect    = "Deny"
        Principal = { Federated = aws_iam_openid_connect_provider.github.arn }
        Action    = "sts:AssumeRoleWithWebIdentity"
        Condition = { StringLike = { "token.actions.githubusercontent.com:sub" = "repo:example-org/example-repo:*" } }
      },
      {
        Effect    = "Allow"
        Principal = { Service = "ec2.amazonaws.com" }
        Action    = "sts:AssumeRoleWithWebIdentity"
        Condition = { StringLike = { "token.actions.githubusercontent.com:sub" = "repo:example-org/example-repo:*" } }
      },
      {
        Effect    = "Allow"
        Principal = { Federated = aws_iam_openid_connect_provider.github.arn }
        Action    = "sts:AssumeRole"
        Condition = { StringLike = { "token.actions.githubusercontent.com:sub" = "repo:example-org/example-repo:*" } }
      },
    ]
  })
}

resource "aws_iam_role" "unresolved_trust_policy" {
  name               = "deployment"
  assume_role_policy = file("trust-policy.json")
}

resource "aws_iam_role" "other_function" {
  name = "deployment"
  assume_role_policy = merge({
    Statement = [{
      Effect    = "Allow"
      Principal = { Federated = aws_iam_openid_connect_provider.github.arn }
      Action    = "sts:AssumeRoleWithWebIdentity"
      Condition = { StringLike = { "token.actions.githubusercontent.com:sub" = "repo:example-org/example-repo:*" } }
    }]
  })
}

resource "aws_iam_role_policy" "not_a_trust_policy" {
  role = "deployment"
  policy = jsonencode({
    Statement = [{
      Effect    = "Allow"
      Principal = { Federated = aws_iam_openid_connect_provider.github.arn }
      Action    = "sts:AssumeRoleWithWebIdentity"
      Condition = { StringLike = { "token.actions.githubusercontent.com:sub" = "repo:example-org/example-repo:*" } }
    }]
  })
}

resource "aws_iam_role" "jsonencode_for_expression" {
  name = "deployment"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { Federated = aws_iam_openid_connect_provider.github.arn }
      Action    = "sts:AssumeRoleWithWebIdentity"
      Condition = {
        StringLike = {
          "token.actions.githubusercontent.com:sub" = [for repo in var.repositories : "repo:example-org/${repo}:*"] # Noncompliant
        }
      }
    }]
  })
}

resource "aws_iam_role" "jsonencode_statements_from_for_expression" {
  name = "deployment"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [for repo in var.repositories : {
      Effect    = "Allow"
      Principal = { Federated = aws_iam_openid_connect_provider.github.arn }
      Action    = "sts:AssumeRoleWithWebIdentity"
      Condition = {
        StringLike = { "token.actions.githubusercontent.com:sub" = "repo:example-org/${repo}:*" } # Noncompliant
      }
    }]
  })
}
