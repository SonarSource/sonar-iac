#!/usr/bin/env bash
# Fails when a copy of the Go or golangci-lint version disagrees with gradle.properties, the single source of both.
# The files checked here cannot read gradle.properties, so they keep their own copy.
# .github/actions/setup-build-env runs this check in every Linux CI job; run it locally after an upgrade.
#
# Usage: build-logic/iac/check-tool-versions.sh
set -euo pipefail

cd "$(dirname "$0")/../.."

go_version=$(sed -n 's/^goVersion=//p' gradle.properties)
golangci_lint_version=$(sed -n 's/^goLangCiLintVersion=//p' gradle.properties)
if [[ -z "$go_version" || -z "$golangci_lint_version" ]]; then
  echo "goVersion and goLangCiLintVersion must be set in gradle.properties" >&2
  exit 1
fi

status=0

# Usage: expect_version <file> <gradle.properties key> <expected version> <version found in the file>
expect_version() {
  local file="$1"
  local key="$2"
  local expected="$3"
  local found="$4"
  if [[ "$found" != "$expected" ]]; then
    # The ::error:: prefix makes GitHub Actions annotate the file; it is plain text elsewhere.
    echo "::error file=$file::$file sets '$found', but gradle.properties sets $key=$expected" >&2
    status=1
  fi
}

expect_version mise.toml goVersion "$go_version" "$(sed -n 's/^go *= *"\(.*\)".*$/\1/p' mise.toml)"
expect_version sonar-helm-for-iac/go.mod goVersion "$go_version" "$(sed -n 's/^go \([^ ]*\).*$/\1/p' sonar-helm-for-iac/go.mod)"
expect_version sonar-helm-for-iac/make.sh goVersion "$go_version" "$(sed -n 's/^readonly GO_VERSION="${GO_VERSION:-\(.*\)}"$/\1/p' sonar-helm-for-iac/make.sh)"
expect_version build-logic/iac/Dockerfile goVersion "$go_version" "$(sed -n 's/^ARG GO_VERSION=\(.*\)$/\1/p' build-logic/iac/Dockerfile)"
expect_version mise.toml goLangCiLintVersion "$golangci_lint_version" "$(sed -n 's/^"aqua:golangci\/golangci-lint" *= *"\(.*\)".*$/\1/p' mise.toml)"

if [[ "$status" -eq 0 ]]; then
  echo "Go $go_version and golangci-lint $golangci_lint_version are set consistently."
fi
exit "$status"
