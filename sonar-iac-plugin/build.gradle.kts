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
import org.sonarsource.cloudnative.gradle.enforceJarSize
import org.sonarsource.cloudnative.gradle.getArchitecture
import org.sonarsource.cloudnative.gradle.getPlatform

plugins {
    id("org.sonarsource.cloud-native.sonar-plugin")
    id("org.sonarsource.cloud-native.sonar-plugin-zip")
    id("org.sonarsource.cloud-native.license-file-generator")
    id("org.sonarsource.cloud-native.go-license-file-generator")
    id("org.sonarsource.cloud-native.project-version-provisioning")
}

description = "SonarSource IaC Analyzer :: Sonar Plugin"

val helmBinaries = configurations.create("helmBinaries") {
    isCanBeConsumed = false
}

val isCrossCompile: Boolean = providers.environmentVariable("GO_CROSS_COMPILE").map { it == "1" }.getOrElse(false)
// The platforms of the Helm binary with `GO_CROSS_COMPILE=1`
val allHelmPlatforms = listOf("darwin-amd64", "darwin-arm64", "linux-amd64", "linux-arm64", "windows-amd64")

dependencies {
    api(libs.jspecify)

    implementation(project(":iac-extensions:terraform"))
    implementation(project(":iac-extensions:cloudformation"))
    implementation(project(":iac-extensions:kubernetes"))
    implementation(project(":iac-extensions:docker"))
    implementation(project(":iac-extensions:arm"))
    implementation(project(":iac-extensions:jvm-framework-config"))
    implementation(project(":sonar-helm-for-iac", "goBinaries"))
    implementation(libs.sonar.analyzer.commons)
    helmBinaries(project(":sonar-helm-for-iac", "goBinaries"))

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testImplementation(libs.sonar.plugin.api.scanner.impl)
    testImplementation(libs.sonar.sensor.test.fixtures)
    testImplementation(libs.sonar.analyzer.test.commons)
    testRuntimeOnly(libs.junit.platform.launcher)

    compileOnly(libs.sonar.plugin.api)
}

// used to be done by sonar-packaging maven plugin
// Plugin-RequiredForLanguages is not possible because of the way Docker files are detected
// More details are mentioned in the DockerSensor
// Technically .properties files are also a blocker here, but they not as important as Docker
// For all other sensors / language it would be possible by using "bicep,json,yaml,terraform"
tasks.jar {
    manifest {
        attributes(
            mapOf(
                "Plugin-ChildFirstClassLoader" to "false",
                "Plugin-Class" to "org.sonar.plugins.iac.IacPlugin",
                "Plugin-Description" to "Code Analyzer for IaC",
                "Plugin-Developers" to "SonarSource Team",
                "Plugin-Display-Version" to version,
                "Plugin-Homepage" to "http://docs.sonarqube.org/display/PLUG/Plugin+Library/iac/sonar-iac-plugin",
                "Plugin-IssueTrackerUrl" to "https://jira.sonarsource.com/projects/SONARIAC",
                "Plugin-Key" to "iac",
                "Plugin-License" to "SSALv1",
                "Plugin-Name" to "IaC Code Quality and Security",
                "Plugin-Organization" to "SonarSource",
                "Plugin-OrganizationUrl" to "https://www.sonarsource.com",
                "Plugin-SourcesUrl" to "https://github.com/SonarSource/sonar-iac/sonar-iac-plugin",
                "Plugin-Version" to project.version,
                "SonarLint-Supported" to "true",
                "Version" to project.version.toString(),
                "Jre-Min-Version" to java.sourceCompatibility.majorVersion
            )
        )
    }
}

tasks.shadowJar {
    minimizeJar = true
    exclude("META-INF/LICENSE*")
    exclude("META-INF/NOTICE*")
    exclude("META-INF/*.RSA")
    exclude("META-INF/*.SF")
    exclude("LICENSE*")
    exclude("NOTICE*")

    val (minSize, maxSize) = if (isCrossCompile) {
        23_000_000L to 24_000_000L
    } else {
        8_000_000L to 9_500_000L
    }
    val logger = project.logger
    doLast {
        enforceJarSize(archiveFile.get().asFile, minSize, maxSize, logger)
    }
}

// The plugin ZIP downloads the Helm binary of the host on demand, see docs/helm-binary.md
val helmPlatforms = if (isCrossCompile) allHelmPlatforms else listOf("${getPlatform()}-${getArchitecture()}")
// One .tar.gz per platform, not the bare binary, under `resources/`: the server serves a resource of the ZIP uncompressed, so the
// download is about 3.5 MB instead of about 9.5 MB, and the archive keeps the mode 0755 that a downloaded bare file loses.
// `ResourceFetcher.fetchAndExtract` extracts it in the scanner cache.
val helmArchiveTasks = helmPlatforms.map { platform ->
    tasks.register<Tar>("helmArchive-$platform") {
        group = "build"
        description = "Packs sonar-helm-for-iac for $platform into the static resources of the plugin ZIP"
        compression = Compression.GZIP
        archiveFileName = "sonar-helm-for-iac-$version-$platform.tar.gz"
        destinationDirectory = layout.buildDirectory.dir("helm-archives")
        dependsOn(helmBinaries)
        from(zipTree(helmBinaries.elements.map { it.single().asFile })) {
            include("sonar-helm-for-iac-$platform")
            // Gradle 9 archives give every file the mode 0644
            filePermissions { unix("rwxr-xr-x") }
        }
    }
}

// For the ZIPs of other plugins of this build, which hold the same archives
val helmArchives: Configuration by configurations.creating {
    isCanBeResolved = false
}
helmArchiveTasks.forEach { artifacts.add(helmArchives.name, it) }

// For the integration tests that install the plugin ZIP
val pluginZipFile: Configuration by configurations.creating {
    isCanBeResolved = false
}
artifacts.add(pluginZipFile.name, tasks.named("pluginZip"))

sonarPluginZip {
    excludeFromJar.add("sonar-helm-for-iac-*")
    resources {
        into("helm") {
            from(helmArchiveTasks)
        }
    }
    // The JAR in the ZIP has no Helm binaries, whatever the platforms the build compiled them for
    jarSize {
        min = 4_500_000L
        max = 5_500_000L
    }
    zipSize {
        if (isCrossCompile) {
            min = 22_500_000L
            max = 23_500_000L
        } else {
            // The binary of a single platform
            min = 7_500_000L
            max = 8_500_000L
        }
    }
}

publishing {
    // By name: the publication of the ZIP holds only the ZIP
    publications.named<MavenPublication>("mavenJava") {
        artifact(tasks.shadowJar) {
            // remove `-all` suffix from the fat jar
            classifier = null
        }
        artifact(tasks.sourcesJar)
        artifact(tasks.javadocJar)
    }
}

publishingConfiguration {
    pomName = "SonarSource IaC Analyzer"
    scmUrl = "https://github.com/SonarSource/sonar-iac"

    license {
        name = "SSALv1"
        url = "https://sonarsource.com/license/ssal/"
        distribution = "repo"
    }
}

goLicenseGenerationConfig {
    packagedBinaries = allHelmPlatforms.map { "sonar-helm-for-iac-$it" }.toSet()
    binaryLicenseFile = project.rootDir.resolve("LICENSE.txt")
    buildGoLicenseFilesDir = project.rootDir.resolve("sonar-helm-for-iac/build/go-licenses")
    generatingGoLicensesGradleTask = ":sonar-helm-for-iac:dockerCompileGo"
}
