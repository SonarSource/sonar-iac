<!-- Sonar Marketing hosts these approved brand assets on its Kentico Kontent CDN (assets-eu-01.kc-usercontent.com). Shared URLs are intentional; consult Marketing before replacing them. -->
<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://assets-eu-01.kc-usercontent.com/ef593040-b591-0198-9506-ed88b30bc023/a23fc7ba-23f0-489a-829d-ed88c0748521/Sonar_Logo_Dark%20Backgrounds.svg">
    <img src="https://assets-eu-01.kc-usercontent.com/ef593040-b591-0198-9506-ed88b30bc023/82c13eba-d95c-4bb8-8007-7ce77c14e043/Sonar_Logo_Light%20Backgrounds.svg" alt="Sonar logo" width="400">
  </picture>
</p>

[![Build Status](https://github.com/SonarSource/sonar-iac-enterprise/actions/workflows/build.yml/badge.svg?branch=master)](https://github.com/SonarSource/sonar-iac-enterprise/actions/workflows/build.yml?query=branch%3Amaster)
[![Quality Gate Status](https://sonarcloud.io/api/project_badges/measure?project=SonarSource_sonar-iac&metric=alert_status)](https://sonarcloud.io/summary/new_code?id=SonarSource_sonar-iac)
[![Coverage](https://sonarcloud.io/api/project_badges/measure?project=SonarSource_sonar-iac&metric=coverage)](https://sonarcloud.io/summary/new_code?id=SonarSource_sonar-iac)

<!-- sonar-marketing:start -->
<!-- Marketing maintains this section. For wording changes, consult the relevant Product Marketing Manager (PMM). Repository CODEOWNERS review accuracy and merge changes. -->

# SonarQube analyzer for Infrastructure-as-Code

This repository contains Sonar's source-available static analyzer for Infrastructure-as-Code (IaC). It finds vulnerabilities and code issues and is used by SonarQube Server, SonarQube Cloud, and SonarQube for IDE.

* **All editions:** Azure Resource Manager, CloudFormation, Docker, JVM framework configuration (Spring, Micronaut, and Quarkus), Kubernetes, Helm, and Terraform
* **Commercial editions only:** Ansible, Azure Pipelines, Docker embedded shell, GitHub Actions, Shell, and generic YAML and JSON

Learn more about [IaC security](https://www.sonarsource.com/solutions/infrastructure-as-code/) and [SonarQube](https://www.sonarsource.com/products/sonarqube/).

<!-- sonar-marketing:end -->

# Features
* 180+ rules
* Supports Azure Resource Manager JSON/Bicep
* Supports CloudFormation JSON/YAML
* Supports Kubernetes YAML and Helm Charts
* Supports Dockerfiles
* Supports Terraform for AWS
  * HCL native syntax for files named with a .tf suffix (JSON format not supported)
  * Terraform for Azure and GCP
* Supports configuration files for Spring, Micronaut and Quarkus
* Domains Covered:
  * AWS S3 Buckets
  * Permissions
  * Encryption at Rest
  * Encryption at Transit (coming soon)
  * Traceability (coming soon)
* Metrics (number of lines, comments, etc.)
* Import of [cfn-lint](https://community.sonarsource.com/t/sonarcloud-can-scan-terraform-and-cloudformation-files-cfn-lint-support/48550) results

## Useful links

* [Sonar Community Forum and issue reporting](https://community.sonarsource.com/)

## Structure
This project is one analyzer/plugin that scans and raises issues on files associated with multiple languages.

The main registration point of the plugin to the API is in `sonar-iac-plugin`. The analyses of the different languages are separated into "extensions", 
which get loaded by the main plugin class and are structured similarly to other analyzers (i.e., parser, visitors, checks, rule resources, etc.)

## Build & Test

### Requirements
* Java 21
* Docker should be installed to perform the build of the Go part inside a container
  * In some environments, importing a custom certificate must be performed during the Docker build. Refer to the [dedicated readme](sonar-helm-for-iac/Readme.md#build-docker-image) for more details.
* Alternatively, to replicate CI setup and use system Go toolchain, set environment variable `CI=true`. Go (version in `gradle.properties`, `goVersion`) and the following dependencies are needed:
  * `golangci-lint` (version in `gradle.properties`, `goLangCiLintVersion`) and `$(go env GOPATH)/bin` on `PATH`

### Setup
To configure build dependencies, run the following command:

```shell
git submodule update --init -- build-logic/common
```
To always get the latest version of the build logic during git operations, set the following configuration:

```shell
git config submodule.recurse true
```
For more information see [README.md](https://github.com/SonarSource/cloud-native-gradle-modules/blob/master/README.md) of cloud-native-gradle-modules.

### Build and run unit tests:
```shell
./gradlew build
```

### Build without running unit tests:

```shell
./gradlew build -x test
```

### Certificate issue during the build
If you are behind a corporate proxy, you might encounter certificate issues during the build, with following error:

```text
ERROR: failed to solve: failed to compute cache key: failed to calculate checksum of ref xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx::yyyyyyyyyyyyyyyyyyyyyyyy: "/Sonar-CloudFlare-Inspection-Cert.cer": not found
```

To fix the issue please copy the certificate to `sonar-helm-for-iac` directory or specify `-DtrafficInspection=false` property during the build:

```shell
./gradlew -DtrafficInspection=false build
```

### Fix code formatting issues

During the Gradle build, a spotless formatting check is executed.
This check can also be triggered manually with `./gradlew spotlessCheck`.
It checks if the code is correctly formatted using standard Sonar rules.
If your build failed, you can fix the formatting just by running:

```shell
./gradlew spotlessApply
```

### Fix license packaging issues
During the Gradle build, a license packaging check is executed.
This check can also be triggered manually with `./gradlew validateLicenseFiles`.
It checks if the license files of third party libraries are correctly packaged to the resource folder according to SonarSource standards.
Since sonar-iac bundles a go binary, we are also including the licenses of all used go dependencies.

If your build failed, you can fix the license packaging by running:

```shell
./gradlew generateLicenseResources
```

Note that this overwrites your current license files in the `resources/licenses` folder.

To update or generate rule descriptions, create a Fine-grained GitHub access token for the RSPEC repository (https://github.com/SonarSource/rspec) with read-only permission and set it as an environment variable named GITHUB_TOKEN.

### Update rule description

Update all rule descriptions.

```shell
./gradlew ruleApiUpdate
```

Update all rule descriptions for a specific language.

```shell
./gradlew ruleApiUpdateArm
./gradlew ruleApiUpdateCloudformation
./gradlew ruleApiUpdateDocker
./gradlew ruleApiUpdateKubernetes
./gradlew ruleApiUpdateTerraform
```

### Generate new rule description

To fetch static files for a rule SXXXX from RSPEC for one of the languages, execute the following command:
```shell
./gradlew ruleApiGenerateRuleArm -Prule=SXXXX
./gradlew ruleApiGenerateRuleCloudformation -Prule=SXXXX
./gradlew ruleApiGenerateRuleDocker -Prule=SXXXX
./gradlew ruleApiGenerateRuleKubernetes -Prule=SXXXX
./gradlew ruleApiGenerateRuleTerraform -Prule=SXXXX
```

Additionally, an optional property `-Pbranch=<branch name>` can be set to fetch rule metadata from a specific branch.

### Generate metadata for external linter rules

To update rules from external linters (Hadolint, TFLint, CfnLint, Ansible Lint, Actionlint, Spectral) from their upstream sources, execute the following command:

```shell
./gradlew generateExternalRules
```

This will update all external linter rules across all extensions. To update rules for a specific extension, run the task `generateExternalRules` on a specific Gradle subproject, for example `:iac-extensions:terraform:generateExternalRules`.

These tasks automatically download the latest rule documentation from upstream sources and regenerate the `rules.json` files.

# License

Copyright 2021-2026 SonarSource.

SonarQube analyzers released after November 29, 2024, including patch fixes for prior versions,
are published under the [Sonar Source-Available License Version 1 (SSALv1)](LICENSE.txt).

See individual files for details that specify the license applicable to each file.
Files subject to the SSALv1 will be noted in their headers.
