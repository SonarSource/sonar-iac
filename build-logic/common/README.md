# cloud-native-gradle-modules

Common Gradle modules for multiple projects

# Usage in a project
This repository is supposed to be used as a submodule in a project. The Gradle build should then be configured as an include build.

To include this repository as a submodule in a project, run the following command in the project's root directory:
```bash
git submodule add https://github.com/SonarSource/cloud-native-gradle-modules gradle/build-logic
```

Then, in the project's `settings.gradle.kts` file, add `includeBuild` to the `pluginManagement` block:
```kotlin
pluginManagement {
    includeBuild("gradle/build-logic")
}
```

Here we used `gradle/build-logic` as a directory, but the choice is arbitrary.
An example usage can be seen in the [Sonar-Go analyzer](https://github.com/SonarSource/sonar-go/blob/d4b923d43c3183927a32dc0956cbf4e4ec50d8a9/settings.gradle.kts#L17)

### Configure Git to Automatically Checkout Changes in the Submodule

When a newer version of the submodule is integrated into a remote branch, running `git pull` will not automatically update the submodule. Instead, Git will display it as changed, and `git status` will show a message like:
```text
modified:   gradle/build-logic (new commits)
```

To configure Git to automatically checkout changes in the submodule, run the following command:

```bash
git config submodule.recurse true
```

Optionally, run this command with `--global` to apply this configuration globally.

# Common use cases

## Publishing a sonar plugin

* Apply `artifactory-configuration` to the root project to set some defaults
* Apply `sonar-plugin` to the subproject that contains the plugin
* If necessary, re-apply `artifactory-configuration` to the subproject to override the defaults

## Publishing a sonar plugin as ZIP

A plugin can also ship as a ZIP: the plugin JAR under `plugin/` and static files under `resources/`, which the scanner
downloads only when an analysis needs them (Plugin API 14.2 and later). The `sonar-plugin-zip` plugin builds this ZIP,
as the `sonar-plugin-zip` packaging of the sonar-packaging-maven-plugin does in Maven.

### Setup

Apply the plugin next to `sonar-plugin`, in the same project:
```kotlin
plugins {
    id("org.sonarsource.cloud-native.sonar-plugin")
    id("org.sonarsource.cloud-native.sonar-plugin-zip")
}

sonarPluginZip {
    // Only when the final JAR is not the output of `shadowJar`
    pluginJar.fileProvider(obfuscate.map { it.outputs.files.singleFile })
    excludeFromJar.add("sonar-tool-*")
    resources {
        from(toolArchives) {
            into("tool")
        }
    }
    zipSize {
        min = 7_000_000L
        max = 8_000_000L
    }
}
```

### Configuration

| Property                    | Type                  | Default                                   | Description                                                                                            |
|-----------------------------|-----------------------|-------------------------------------------|--------------------------------------------------------------------------------------------------------|
| `pluginJar`                 | `RegularFileProperty` | the output of `shadowJar`                 | The final plugin JAR.                                                                                  |
| `excludeFromJar`            | `SetProperty<String>` | empty                                     | Ant-style patterns of the entries to drop from the copy of the JAR in the ZIP. The JAR itself is kept. |
| `resources`                 | `CopySpec`            | empty                                     | What goes under `resources/`, in any layout.                                                           |
| `artifactId`                | `Property<String>`    | the artifactId of `mavenJava`, and `-zip` | The artifactId of the ZIP, which also names the ZIP and its JAR.                                       |
| `failOnDuplicatedResources` | `Property<Boolean>`   | `false`                                   | Fail, instead of warning, when a file under `resources/` is also in the JAR at the same path.          |
| `zipSize`, `jarSize`        | `min`, `max` in bytes | not checked                               | Size limits of the ZIP and of the JAR in the ZIP, checked as `enforceJarSize` does.                    |

`excludeFromJar` is read when Gradle resolves the inputs of `pluginZip`, and cannot change afterwards, so set it in the build script, not in a task action.

### Layout and tasks

`pluginZip` builds `build/distributions/<artifactId>-<version>.zip`, and `assemble` depends on it.
The ZIP holds exactly one JAR, `plugin/<artifactId>-<version>.jar`: the release to binaries.sonarsource.com and SonarQube for IDE
look for the JAR named after the ZIP. Then `pluginZip` checks the ZIP and fails when:
* the ZIP holds other files than `plugin/<artifactId>-<version>.jar` and files under `resources/`;
* the first entry of the JAR, after the `META-INF/` directory, is not `META-INF/MANIFEST.MF`, or the manifest has no `Plugin-Key`;
* the ZIP or its JAR does not respect `zipSize` or `jarSize`.

When `excludeFromJar` is not empty, `pluginZipJar` copies the plugin JAR without these entries into `build/plugin-zip`.
It uses a `Zip` task, not a `Jar` one, so the manifest is copied unchanged, and keeps the manifest first.
Otherwise, the ZIP holds the plugin JAR unchanged.

Both archives are reproducible, as all Gradle 9 archives: building the same sources again gives the same ZIP,
so the hashes of the resources do not change either. Gradle 9 also gives every file the mode `0644`. Set the mode of an
executable in `resources`, or in the archive task that packs it, for example `filePermissions { unix("rwxr-xr-x") }`.

### Publishing

When `maven-publish` is applied, the plugin adds the publication `pluginZip`, with the ZIP as its only artifact and the
artifactId of `sonarPluginZip.artifactId`. With `publishing-configuration`, it is signed and has the POM of `mavenJava`,
and `artifactory-configuration` publishes it with `mavenJava`. Add artifacts to `mavenJava` by name
(`publications.named<MavenPublication>("mavenJava")`): `publications.withType<MavenPublication>` also reaches `pluginZip`.

To release the ZIP:
* add `<groupId>:<artifactId>-zip:zip` to `artifactsToPublish` in `artifactoryConfiguration`;
* set `publishToBinaries: true` in the release workflow, so that the release also publishes the ZIP to binaries.sonarsource.com.

## Building a Go executable

* Apply `go-binary-builder` script to the subproject that contains the Go code
  * It expects `make.sh` and `make.bat` scripts to be present in the same directory as `build.gradle[.kts]`
* Configure the `goBuild` extension
* Go-related tasks are automatically linked to `test`, `assemble`, `check`, and `build` tasks
* A configuration `goBinaries` is created, and it can be used to depend on the Go binaries like
  `implementation(projects(":go-subprojcet", "goBinaries"))`

## Generating license files for a plugin

The `license-file-generator` plugin generates license files for third-party runtime dependencies and bundles them into the plugin's resources folder.

### Setup

Apply the plugin to the subproject that packages the plugin (usually `sonar-<language>-plugin`):
```kotlin
plugins {
    id("org.sonarsource.cloud-native.license-file-generator")
}
```

### Configuration

The plugin exposes a `licenseGenerationConfig` extension with the following options:

| Property                     | Type                | Default                                                         | Description                                                              |
|------------------------------|---------------------|-----------------------------------------------------------------|--------------------------------------------------------------------------|
| `projectLicenseFile`         | `File`              | `../LICENSE.txt` (one level above the plugin project directory) | The project's own license file.                                          |
| `dependencyLicenseOverrides` | `Map<String, File>` | empty                                                           | Per-dependency license file overrides. Keys use the `group:name` format. |

Example configuration (Groovy DSL):
```groovy
licenseGenerationConfig {
    projectLicenseFile.set(file("../LICENSE.txt"))
    dependencyLicenseOverrides.put("com.salesforce:apex-jorje-lsp-minimized", file("../build-logic/common/gradle-modules/src/main/resources/licenses/BSD-3.txt"))
}
```

Example configuration (Kotlin DSL):
```kotlin
licenseGenerationConfig {
    projectLicenseFile.set(file("../LICENSE.txt"))
    dependencyLicenseOverrides.put("com.salesforce:apex-jorje-lsp-minimized", file("../build-logic/common/gradle-modules/src/main/resources/licenses/BSD-3.txt"))
}
```

Use `dependencyLicenseOverrides` when the plugin cannot automatically resolve the correct license for a dependency (e.g., the dependency jar does not include a license file and its POM license title is not recognized).

### Available bundled license files

The following license files are bundled in this module and can be referenced in overrides:
`0BSD.txt`, `Apache-2.0.txt`, `BSD-2.txt`, `BSD-3.txt`, `GNU-LGPL-3.txt`, `Go.txt`, `lgpl-2.1.txt`, `MIT.txt`

### Tasks

| Task                       | Description                                                                                                   |
|----------------------------|---------------------------------------------------------------------------------------------------------------|
| `generateLicenseReport`    | Generates license files into the build directory.                                                             |
| `generateLicenseResources` | Copies generated license files to `src/main/resources/licenses/`. Run this to update committed license files. |
| `validateLicenseFiles`     | Validates that committed license files match the generated ones. Runs as part of `check`.                     |

### Workflow

1. Apply the plugin and configure `licenseGenerationConfig` if needed
2. Run `./gradlew generateLicenseResources` to generate and copy license files into `src/main/resources/licenses/`
3. Commit the generated files
4. The `check` task will automatically validate that committed license files are up-to-date via `validateLicenseFiles`

Generated third-party license files always use LF line endings, so `generateLicenseResources` produces the same files on Windows, macOS and Linux.
The project `LICENSE.txt` is copied as-is, with its original line endings.
`validateLicenseFiles` compares every license file and treats CRLF and LF line endings as equal,
so it also passes on Windows, where Git can check out the committed files with CRLF line endings (for example, with `* text=auto`).
