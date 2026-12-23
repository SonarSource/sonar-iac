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

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.jar.Attributes
import java.util.jar.JarFile
import java.util.jar.Manifest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.gradle.api.GradleException
import org.gradle.api.logging.Logging
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class SonarPluginZipTest {
    private val logger = Logging.getLogger(SonarPluginZipTest::class.java)

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `a ZIP with one plugin JAR and resources is valid`() {
        val zip = createZip(
            "plugin/" to null,
            "plugin/sample-plugin-zip-1.0.jar" to pluginJar(),
            "resources/" to null,
            "resources/helm/binary.tar.gz" to "binary".toByteArray()
        )

        assertThat(verifySonarPluginZip(zip, "sample-plugin-zip-1.0.jar", false, logger)).isEmpty()
    }

    @Test
    fun `a ZIP without resources is valid`() {
        val zip = createZip("plugin/sample-plugin-zip-1.0.jar" to pluginJar())

        assertThat(verifySonarPluginZip(zip, "sample-plugin-zip-1.0.jar", true, logger)).isEmpty()
    }

    @Test
    fun `a ZIP with a file outside plugin and resources is not valid`() {
        val zip = createZip(
            "plugin/sample-plugin-zip-1.0.jar" to pluginJar(),
            "README.txt" to "readme".toByteArray()
        )

        assertThatThrownBy { verifySonarPluginZip(zip, "sample-plugin-zip-1.0.jar", false, logger) }
            .isInstanceOf(GradleException::class.java)
            .hasMessageContaining("must only hold plugin/ and resources/, but also holds: README.txt")
    }

    @Test
    fun `a ZIP without a plugin JAR is not valid`() {
        val zip = createZip("resources/helm/binary.tar.gz" to "binary".toByteArray())

        assertThatThrownBy { verifySonarPluginZip(zip, "sample-plugin-zip-1.0.jar", false, logger) }
            .isInstanceOf(GradleException::class.java)
            .hasMessageContaining("must hold exactly one file under plugin/, plugin/sample-plugin-zip-1.0.jar, but holds: none")
    }

    @Test
    fun `a ZIP with two files under plugin is not valid`() {
        val zip = createZip(
            "plugin/sample-plugin-zip-1.0.jar" to pluginJar(),
            "plugin/other-plugin-1.0.jar" to pluginJar()
        )

        assertThatThrownBy { verifySonarPluginZip(zip, "sample-plugin-zip-1.0.jar", false, logger) }
            .isInstanceOf(GradleException::class.java)
            .hasMessageContaining("but holds: plugin/sample-plugin-zip-1.0.jar, plugin/other-plugin-1.0.jar")
    }

    @Test
    fun `a ZIP whose JAR is not named after the ZIP is not valid`() {
        val zip = createZip("plugin/sample-plugin-1.0-all.jar" to pluginJar())

        assertThatThrownBy { verifySonarPluginZip(zip, "sample-plugin-zip-1.0.jar", false, logger) }
            .isInstanceOf(GradleException::class.java)
            .hasMessageContaining("but holds: plugin/sample-plugin-1.0-all.jar")
    }

    @Test
    fun `a plugin JAR without Plugin-Key is not valid`() {
        val zip = createZip("plugin/sample-plugin-zip-1.0.jar" to pluginJar(pluginKey = null))

        assertThatThrownBy { verifySonarPluginZip(zip, "sample-plugin-zip-1.0.jar", false, logger) }
            .isInstanceOf(GradleException::class.java)
            .hasMessageEndingWith("!/plugin/sample-plugin-zip-1.0.jar has no Plugin-Key in its manifest")
    }

    @Test
    fun `a plugin JAR with a blank Plugin-Key is not valid`() {
        val zip = createZip("plugin/sample-plugin-zip-1.0.jar" to pluginJar(pluginKey = " "))

        assertThatThrownBy { verifySonarPluginZip(zip, "sample-plugin-zip-1.0.jar", false, logger) }
            .isInstanceOf(GradleException::class.java)
            .hasMessageContaining("has no Plugin-Key in its manifest")
    }

    @Test
    fun `a plugin JAR whose manifest is not the first entry is not valid`() {
        val zip = createZip("plugin/sample-plugin-zip-1.0.jar" to pluginJar(manifestFirst = false))

        assertThatThrownBy { verifySonarPluginZip(zip, "sample-plugin-zip-1.0.jar", false, logger) }
            .isInstanceOf(GradleException::class.java)
            .hasMessageEndingWith("!/plugin/sample-plugin-zip-1.0.jar has no META-INF/MANIFEST.MF as its first entry")
    }

    @Test
    fun `a plugin JAR whose manifest follows the META-INF directory is valid`() {
        val zip = createZip("plugin/sample-plugin-zip-1.0.jar" to pluginJar(metaInfDirectoryFirst = true))

        assertThat(verifySonarPluginZip(zip, "sample-plugin-zip-1.0.jar", false, logger)).isEmpty()
    }

    @Test
    fun `resources also in the plugin JAR are reported`() {
        val zip = createZip(
            "plugin/sample-plugin-zip-1.0.jar" to pluginJar("helm/binary.tar.gz", "org/example/Plugin.class"),
            "resources/helm/binary.tar.gz" to "binary".toByteArray(),
            "resources/helm/other.tar.gz" to "other".toByteArray()
        )

        assertThat(verifySonarPluginZip(zip, "sample-plugin-zip-1.0.jar", false, logger)).containsExactly("helm/binary.tar.gz")
    }

    @Test
    fun `resources also in the plugin JAR fail the build when configured`() {
        val zip = createZip(
            "plugin/sample-plugin-zip-1.0.jar" to pluginJar("helm/binary.tar.gz"),
            "resources/helm/binary.tar.gz" to "binary".toByteArray()
        )

        assertThatThrownBy { verifySonarPluginZip(zip, "sample-plugin-zip-1.0.jar", true, logger) }
            .isInstanceOf(GradleException::class.java)
            .hasMessageContaining("holds these files both in plugin/sample-plugin-zip-1.0.jar and under resources/: helm/binary.tar.gz")
    }

    @Test
    fun `resources are compared by their path relative to resources`() {
        val zip = createZip(
            "plugin/sample-plugin-zip-1.0.jar" to pluginJar("resources/helm/binary.tar.gz", "binary.tar.gz"),
            "resources/helm/binary.tar.gz" to "binary".toByteArray()
        )

        assertThat(verifySonarPluginZip(zip, "sample-plugin-zip-1.0.jar", true, logger)).isEmpty()
    }

    @Test
    fun `the entries of a plugin JAR are read without its manifest and directories`() {
        val entries = pluginJar("org/", "org/example/Plugin.class", "helm/binary").inputStream().use {
            readPluginJarEntries(it, "sample.jar")
        }

        assertThat(entries).containsExactlyInAnyOrder("org/example/Plugin.class", "helm/binary")
    }

    @Test
    fun `size limits that are not set are not checked`() {
        val file = tempDir.resolve("file.zip").apply { writeBytes(ByteArray(10)) }

        enforceSizeLimits(file, null, null, logger)
        enforceSizeLimits(file, 10, null, logger)
        enforceSizeLimits(file, null, 10, logger)
    }

    @Test
    fun `a file smaller than the minimum size fails the build`() {
        val file = tempDir.resolve("file.zip").apply { writeBytes(ByteArray(10)) }

        assertThatThrownBy { enforceSizeLimits(file, 11, null, logger) }
            .isInstanceOf(GradleException::class.java)
            .hasMessageEndingWith("file.zip size (10) too small. Min is 11")
    }

    @Test
    fun `a file larger than the maximum size fails the build`() {
        val file = tempDir.resolve("file.zip").apply { writeBytes(ByteArray(10)) }

        assertThatThrownBy { enforceSizeLimits(file, null, 9, logger) }
            .isInstanceOf(GradleException::class.java)
            .hasMessageEndingWith("file.zip size (10) too large. Max is 9")
    }

    /** A ZIP with the given entries, in this order; a `null` content makes a directory. */
    private fun createZip(vararg entries: Pair<String, ByteArray?>): File {
        val zip = tempDir.resolve("sample-plugin-zip-1.0.zip")
        zip.outputStream().use { writeZip(it, entries.toList()) }
        return zip
    }

    private fun pluginJar(
        vararg files: String,
        pluginKey: String? = "sample",
        manifestFirst: Boolean = true,
        metaInfDirectoryFirst: Boolean = false,
    ): ByteArray {
        val manifest = Manifest().apply {
            mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
            if (pluginKey != null) {
                mainAttributes.putValue(PLUGIN_KEY_ATTRIBUTE, pluginKey)
            }
        }
        val manifestBytes = ByteArrayOutputStream().also { manifest.write(it) }.toByteArray()
        val fileEntries = files.map { it to if (it.endsWith("/")) null else it.toByteArray() }
        val metaInfDirectory: List<Pair<String, ByteArray?>> = if (metaInfDirectoryFirst) listOf("META-INF/" to null) else emptyList()
        val manifestEntries = metaInfDirectory + (JarFile.MANIFEST_NAME to manifestBytes)
        val entries = if (manifestFirst) manifestEntries + fileEntries else fileEntries + ("other.txt" to ByteArray(1)) + manifestEntries
        return ByteArrayOutputStream().also { writeZip(it, entries) }.toByteArray()
    }

    private fun writeZip(
        output: OutputStream,
        entries: List<Pair<String, ByteArray?>>,
    ) {
        ZipOutputStream(output).use { zipOutput ->
            for ((name, content) in entries) {
                zipOutput.putNextEntry(ZipEntry(name))
                if (content != null) {
                    zipOutput.write(content)
                }
                zipOutput.closeEntry()
            }
        }
    }
}
