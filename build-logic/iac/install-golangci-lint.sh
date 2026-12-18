#!/usr/bin/env bash
# Installs golangci-lint with its official installer, pinned to a reviewed revision and verified by checksum.
# This is the only copy of the pin: .github/actions/setup-build-env (CI) and build-logic/iac/Dockerfile (local builds)
# both run this script. The version to install is goLangCiLintVersion in gradle.properties.
#
# Usage: install-golangci-lint.sh <version, e.g. 2.14.0> <binary directory>
set -euo pipefail

readonly INSTALLER_URL="https://raw.githubusercontent.com/golangci/golangci-lint/f838df1edb6265abbfa24f5cbb7381b21c735642/install.sh"
readonly INSTALLER_SHA256="1022ddb4d87ed252350ed03fc9677e250a4ae95cc6bcd4658c2a20a8a23d390f"

if [[ "$#" -ne 2 || -z "$1" || -z "$2" ]]; then
  echo "Usage: $0 <version> <binary directory>" >&2
  exit 1
fi
readonly version="$1"
readonly bin_dir="$2"

installer=$(mktemp)
trap 'rm -f "$installer"' EXIT

curl --proto "=https" -sSfL "$INSTALLER_URL" -o "$installer"
actual_sha256=$(sha256sum "$installer" | cut -d' ' -f1)
if [[ "$actual_sha256" != "$INSTALLER_SHA256" ]]; then
  echo "golangci-lint install script checksum mismatch: expected $INSTALLER_SHA256, got $actual_sha256" >&2
  exit 1
fi

sh "$installer" -b "$bin_dir" "v${version}"
