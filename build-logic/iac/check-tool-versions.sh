#!/usr/bin/env bash
# Fails when a copy of the Go version disagrees with goVersion in gradle.properties, the single source of the Go and
# golangci-lint versions. The files checked here cannot read gradle.properties, so they keep their own copy.
# .github/actions/setup-build-env runs this check in every Linux CI job; run it locally after a Go upgrade.
#
# Usage: build-logic/iac/check-tool-versions.sh
set -euo pipefail

cd "$(dirname "$0")/../.."

go_version=$(sed -n 's/^goVersion=//p' gradle.properties)
if [[ -z "$go_version" ]]; then
  echo "goVersion must be set in gradle.properties" >&2
  exit 1
fi

status=0

# Usage: expect_go_version <file> <version found in the file>
expect_go_version() {
  local file="$1"
  local found="$2"
  if [[ "$found" != "$go_version" ]]; then
    # The ::error:: prefix makes GitHub Actions annotate the file; it is plain text elsewhere.
    echo "::error file=$file::$file sets Go '$found', but gradle.properties sets goVersion=$go_version" >&2
    status=1
  fi
}

expect_go_version mise.toml "$(sed -n 's/^go *= *"\(.*\)".*$/\1/p' mise.toml)"
expect_go_version sonar-helm-for-iac/go.mod "$(sed -n 's/^go \([^ ]*\).*$/\1/p' sonar-helm-for-iac/go.mod)"
expect_go_version sonar-helm-for-iac/make.sh "$(sed -n 's/^readonly GO_VERSION="${GO_VERSION:-\(.*\)}"$/\1/p' sonar-helm-for-iac/make.sh)"
expect_go_version build-logic/iac/Dockerfile "$(sed -n 's/^ARG GO_VERSION=\(.*\)$/\1/p' build-logic/iac/Dockerfile)"

if [[ "$status" -eq 0 ]]; then
  echo "Go $go_version is set consistently."
fi
exit "$status"
