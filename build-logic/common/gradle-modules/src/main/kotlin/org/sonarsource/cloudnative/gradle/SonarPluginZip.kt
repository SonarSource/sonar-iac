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
package org.sonarsource.cloudnative.gradle

import java.io.File
import java.io.InputStream
import java.util.jar.JarInputStream
import java.util.zip.ZipFile
import org.gradle.api.Action
import org.gradle.api.GradleException
import org.gradle.api.file.CopySpec
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.logging.Logger
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Nested

/** Name of the Maven publication of the ZIP, next to `mavenJava`. */
const val PLUGIN_ZIP_PUBLICATION = "pluginZip"

/** The directory of the ZIP that holds the plugin JAR. */
const val PLUGIN_ZIP_JAR_DIR = "plugin/"

/** The directory of the ZIP that holds the static resources the scanner downloads on demand. */
const val PLUGIN_ZIP_RESOURCES_DIR = "resources/"

const val PLUGIN_KEY_ATTRIBUTE = "Plugin-Key"

/**
 * Configuration of the ZIP of a Sonar plugin: the plugin JAR under `plugin/` and static resources under `resources/`,
 * which the scanner downloads only when an analysis needs them.
 */
abstract class SonarPluginZip(
    /** What goes under `resources/` in the ZIP, in any layout. */
    val resources: CopySpec,
) {
    /** The final plugin JAR. Default: the output of `shadowJar`. */
    abstract val pluginJar: RegularFileProperty

    /**
     * Ant-style patterns of the entries to drop from the copy of the plugin JAR in the ZIP, for example `sonar-helm-for-iac-*`.
     * The plugin JAR itself is not changed. Read when the tasks are configured, and final from then on.
     */
    abstract val excludeFromJar: SetProperty<String>

    /** The artifactId of the ZIP, which also names the ZIP and its JAR. Default: the artifactId of `mavenJava`, followed by `-zip`. */
    abstract val artifactId: Property<String>

    /**
     * Whether a file under `resources/` that the plugin JAR also holds fails the build. Default: `false`, which only logs a warning.
     */
    abstract val failOnDuplicatedResources: Property<Boolean>

    /** Size limits of the ZIP, in bytes. */
    @get:Nested
    abstract val zipSize: SizeLimits

    /** Size limits of the plugin JAR in the ZIP, in bytes. */
    @get:Nested
    abstract val jarSize: SizeLimits

    fun resources(action: Action<CopySpec>) {
        action.execute(resources)
    }

    fun zipSize(action: Action<SizeLimits>) {
        action.execute(zipSize)
    }

    fun jarSize(action: Action<SizeLimits>) {
        action.execute(jarSize)
    }
}

/** Size limits of a file, in bytes. A limit that is not set is not checked. */
interface SizeLimits {
    val min: Property<Long>
    val max: Property<Long>
}

/**
 * Fails when [file] is smaller than the [SizeLimits.min] or larger than the [SizeLimits.max] that are set.
 */
fun enforceSizeLimits(
    file: File,
    min: Long?,
    max: Long?,
    logger: Logger,
) {
    if (min != null || max != null) {
        enforceJarSize(file, min ?: 0L, max ?: Long.MAX_VALUE, logger)
    }
}

/**
 * Checks the layout of a ZIP plugin, as the scanner and the release pipeline expect it:
 * * only `plugin/` and `resources/` at the root;
 * * exactly one JAR under `plugin/`, named [expectedJarName];
 * * a JAR whose first entry is `META-INF/MANIFEST.MF`, so that `JarInputStream` finds it, and whose manifest has a `Plugin-Key`.
 *
 * A file under `resources/` that the JAR also holds at the same path fails the build when [failOnDuplicatedResources] is set,
 * and is logged as a warning otherwise.
 *
 * @return the paths of the resources that the JAR also holds
 */
fun verifySonarPluginZip(
    zip: File,
    expectedJarName: String,
    failOnDuplicatedResources: Boolean,
    logger: Logger,
): List<String> {
    ZipFile(zip).use { zipFile ->
        val files = zipFile.entries().asSequence().filterNot { it.isDirectory }.toList()
        val unexpectedFiles = files.map { it.name }
            .filterNot { it.startsWith(PLUGIN_ZIP_JAR_DIR) || it.startsWith(PLUGIN_ZIP_RESOURCES_DIR) }
        if (unexpectedFiles.isNotEmpty()) {
            throw GradleException(
                "${zip.path} must only hold $PLUGIN_ZIP_JAR_DIR and $PLUGIN_ZIP_RESOURCES_DIR, but also holds: ${unexpectedFiles.joinToString()}"
            )
        }

        val jarFiles = files.filter { it.name.startsWith(PLUGIN_ZIP_JAR_DIR) }
        val expectedJarEntry = PLUGIN_ZIP_JAR_DIR + expectedJarName
        if (jarFiles.map { it.name } != listOf(expectedJarEntry)) {
            throw GradleException(
                "${zip.path} must hold exactly one file under $PLUGIN_ZIP_JAR_DIR, $expectedJarEntry, " +
                    "but holds: ${jarFiles.joinToString { it.name }.ifEmpty { "none" }}"
            )
        }
        val jarEntryNames = zipFile.getInputStream(jarFiles.single()).use { readPluginJarEntries(it, "${zip.path}!/$expectedJarEntry") }

        val duplicatedResources = files.map { it.name }
            .filter { it.startsWith(PLUGIN_ZIP_RESOURCES_DIR) }
            .map { it.removePrefix(PLUGIN_ZIP_RESOURCES_DIR) }
            .filter { it in jarEntryNames }
        if (duplicatedResources.isNotEmpty()) {
            val message = "${zip.path} holds these files both in $expectedJarEntry and under $PLUGIN_ZIP_RESOURCES_DIR: " +
                "${duplicatedResources.joinToString()}. Exclude them from the JAR with `sonarPluginZip.excludeFromJar` " +
                "to avoid shipping them twice."
            if (failOnDuplicatedResources) {
                throw GradleException(message)
            }
            logger.warn("Warning: $message")
        }
        return duplicatedResources
    }
}

/**
 * Checks that a plugin JAR starts with its manifest and that the manifest has a `Plugin-Key`.
 *
 * @return the names of the files in the JAR, except the manifest
 */
fun readPluginJarEntries(
    jar: InputStream,
    displayName: String,
): Set<String> {
    JarInputStream(jar).use { jarInput ->
        val manifest = jarInput.manifest
            ?: throw GradleException("$displayName has no META-INF/MANIFEST.MF as its first entry")
        if (manifest.mainAttributes.getValue(PLUGIN_KEY_ATTRIBUTE).isNullOrBlank()) {
            throw GradleException("$displayName has no $PLUGIN_KEY_ATTRIBUTE in its manifest")
        }
        return generateSequence { jarInput.nextJarEntry }
            .filterNot { it.isDirectory }
            .map { it.name }
            .toSet()
    }
}
