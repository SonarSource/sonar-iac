/*
 * SonarSource Cloud Native Gradle Modules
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
import java.util.jar.JarFile
import org.sonarsource.cloudnative.gradle.PLUGIN_ZIP_PUBLICATION
import org.sonarsource.cloudnative.gradle.PublishingConfiguration
import org.sonarsource.cloudnative.gradle.SonarPluginZip
import org.sonarsource.cloudnative.gradle.configureSonarPom
import org.sonarsource.cloudnative.gradle.enforceSizeLimits
import org.sonarsource.cloudnative.gradle.verifySonarPluginZip

/**
 * Builds a Sonar plugin as a ZIP, as `sonar-plugin-zip` packaging does in Maven:
 * `<artifactId>-<version>.zip` holds `plugin/<artifactId>-<version>.jar` and the files under `resources/`, which the scanner
 * downloads only when an analysis needs them. Apply it next to `org.sonarsource.cloud-native.sonar-plugin`.
 */
plugins {
    id("org.sonarsource.cloud-native.base")
}

val sonarPluginZip = extensions.create<SonarPluginZip>("sonarPluginZip", copySpec())
sonarPluginZip.excludeFromJar.convention(emptySet())
sonarPluginZip.excludeFromJar.finalizeValueOnRead()
sonarPluginZip.failOnDuplicatedResources.convention(false)
sonarPluginZip.artifactId.convention(
    provider {
        val mainPublication = extensions.findByType<PublishingExtension>()
            ?.publications
            ?.withType<MavenPublication>()
            ?.findByName("mavenJava")
        "${mainPublication?.artifactId ?: project.name}-zip"
    }
)
pluginManager.withPlugin("com.gradleup.shadow") {
    // The Shadow plugin registers `shadowJar` once the Java plugin is applied
    pluginManager.withPlugin("java") {
        sonarPluginZip.pluginJar.convention(tasks.named<Jar>("shadowJar").flatMap { it.archiveFile })
    }
}

val zipBaseName = sonarPluginZip.artifactId.zip(provider { project.version.toString() }) { artifactId, version -> "$artifactId-$version" }
// The JAR in the ZIP is named after the ZIP, whatever the name of the plugin JAR, as `ZipPackagingMojo` names it in Maven:
// the release explodes the ZIP on binaries.sonarsource.com only when it holds `plugin/<name of the ZIP without .zip>.jar`,
// and SonarQube for IDE downloads the JAR from that path.
val jarFileName = zipBaseName.map { "$it.jar" }

val pluginZipJar = tasks.register<Zip>("pluginZipJar") {
    group = "build"
    description = "Copies the plugin JAR without the entries of sonarPluginZip.excludeFromJar, for the ZIP of the plugin."

    archiveFileName = jarFileName
    destinationDirectory = layout.buildDirectory.dir("plugin-zip")
    // This task writes the JAR that goes into the ZIP, not the ZIP: a copy of the plugin JAR without the excluded entries.
    // It is a `Zip` task because a `Jar` task would write a new `META-INF/MANIFEST.MF` into that copy, instead of the manifest
    // of the plugin JAR. `JarInputStream` reads the manifest only when it is one of the first entries of the JAR, so the copy
    // starts with it: the entries keep the order of the specs below, while Gradle would sort them in a reproducible archive.
    // The plugin JAR is always read in the same order, so identical builds still give the same JAR.
    isReproducibleFileOrder = false
    val pluginJarTree = zipTree(sonarPluginZip.pluginJar)
    dependsOn(sonarPluginZip.pluginJar)
    from(pluginJarTree) {
        include(JarFile.MANIFEST_NAME)
    }
    // A provider, so that `excludeFromJar` is read once Gradle resolves the inputs of this task, not when it configures it:
    // a build can create the task before its `sonarPluginZip {}` block runs.
    val entriesAfterManifest = sonarPluginZip.excludeFromJar.map { excludes ->
        pluginJarTree.matching {
            exclude(JarFile.MANIFEST_NAME)
            exclude(excludes)
        }
    }
    // The block makes it a child spec, copied after the one of the manifest; the task's own sources would come first
    from(entriesAfterManifest) {}
}

// The plugin JAR as is when nothing is excluded from it
val zipJar = sonarPluginZip.excludeFromJar.flatMap { excludes ->
    if (excludes.isEmpty()) sonarPluginZip.pluginJar else pluginZipJar.flatMap { it.archiveFile }
}

val pluginZip = tasks.register<Zip>("pluginZip") {
    group = "build"
    description = "Builds the ZIP of the plugin: the plugin JAR under plugin/ and static resources under resources/."

    archiveFileName = zipBaseName.map { "$it.zip" }
    destinationDirectory = layout.buildDirectory.dir("distributions")
    val zipJarFileName = jarFileName
    into("plugin") {
        from(zipJar)
        rename { zipJarFileName.get() }
    }
    into("resources") {
        with(sonarPluginZip.resources)
    }

    val zipJarFile = zipJar.map { it.asFile }
    val failOnDuplicatedResources = sonarPluginZip.failOnDuplicatedResources
    val zipMinSize = sonarPluginZip.zipSize.min
    val zipMaxSize = sonarPluginZip.zipSize.max
    val jarMinSize = sonarPluginZip.jarSize.min
    val jarMaxSize = sonarPluginZip.jarSize.max
    inputs.property("failOnDuplicatedResources", failOnDuplicatedResources)
    inputs.property("zipMinSize", zipMinSize).optional(true)
    inputs.property("zipMaxSize", zipMaxSize).optional(true)
    inputs.property("jarMinSize", jarMinSize).optional(true)
    inputs.property("jarMaxSize", jarMaxSize).optional(true)
    doLast {
        val zipFile = archiveFile.get().asFile
        verifySonarPluginZip(zipFile, zipJarFileName.get(), failOnDuplicatedResources.get(), logger)
        enforceSizeLimits(zipJarFile.get(), jarMinSize.orNull, jarMaxSize.orNull, logger)
        enforceSizeLimits(zipFile, zipMinSize.orNull, zipMaxSize.orNull, logger)
    }
}

tasks.matching { it.name == "assemble" }.configureEach {
    dependsOn(pluginZip)
}

pluginManager.withPlugin("maven-publish") {
    // Signed like `mavenJava`: `publishing-configuration` signs every publication
    val publication = extensions.getByType<PublishingExtension>().publications.create<MavenPublication>(PLUGIN_ZIP_PUBLICATION) {
        artifact(pluginZip)
    }
    // MavenPublication.artifactId is not lazy
    afterEvaluate {
        publication.artifactId = sonarPluginZip.artifactId.get()
    }
    pluginManager.withPlugin("org.sonarsource.cloud-native.publishing-configuration") {
        publication.pom {
            configureSonarPom(extensions.getByType<PublishingConfiguration>(), project.description)
        }
    }
}
