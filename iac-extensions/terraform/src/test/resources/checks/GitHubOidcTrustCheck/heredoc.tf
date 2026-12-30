resource "aws_iam_role" "heredoc" {
  name               = "deployment"
  assume_role_policy = <<EOF
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Effect": "Allow",
      "Principal": { "Federated": "${aws_iam_openid_connect_provider.github.arn}" },
      "Action": "sts:AssumeRoleWithWebIdentity",
      "Condition": {
        "StringLike": {
          "token.actions.githubusercontent.com:sub": [
            "repo:${var.github_org}/example-repo:*",
            "repo:${var.github_org}/${var.repository}:ref:refs/heads/main",
            "repo:example-org/example-repo:ref:refs/heads/release-$${*}",
            "${var.subject}",
            "repo:example-org/example-repo:%{if var.any_context}*%{else}ref:refs/heads/main%{endif}"
          ]
        }
      }
    }
  ]
}
EOF
}

resource "aws_iam_role" "heredoc_escape_without_version" {
  name               = "deployment"
  assume_role_policy = <<-EOT
    {
      "Statement": {
        "Effect": "Allow",
        "Principal": { "Federated": "${aws_iam_openid_connect_provider.github.arn}" },
        "Action": ["sts:AssumeRoleWithWebIdentity"],
        "Condition": {
          "StringLike": { "token.actions.githubusercontent.com:sub": "repo:example-org/example-repo:ref:refs/heads/release-$${*}" }
        }
      }
    }
  EOT
}

resource "aws_iam_role" "heredoc_not_json" {
  name               = "deployment"
  assume_role_policy = <<EOT
token.actions.githubusercontent.com:sub repo:example-org/example-repo:*
EOT
}
