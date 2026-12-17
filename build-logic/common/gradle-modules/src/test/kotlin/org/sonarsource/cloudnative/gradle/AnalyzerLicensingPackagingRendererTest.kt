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

import com.github.jk1.license.ConfigurationData
import com.github.jk1.license.License
import com.github.jk1.license.LicenseFileData
import com.github.jk1.license.LicenseFileDetails
import com.github.jk1.license.ModuleData
import com.github.jk1.license.PomData
import com.github.jk1.license.ProjectData
import java.io.File
import org.assertj.core.api.Assertions.assertThat
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class AnalyzerLicensingPackagingRendererTest {
    @TempDir
    lateinit var buildOutputDir: File

    private lateinit var licensesDir: File

    @BeforeEach
    fun setUp() {
        licensesDir = buildOutputDir.resolve("licenses").apply { mkdirs() }
    }

    @Test
    fun `license from the plugin resources is written with LF line endings`() {
        val module = ModuleData("org.example", "from-pom", "1.0").apply {
            poms.add(PomData("from-pom", null, null, null, mutableSetOf(License("MIT License"))))
        }

        render(module)

        val generated = licensesDir.resolve("org.example.from-pom-LICENSE.txt").readBytes()
        val resource = resourceBytes("/licenses/MIT.txt")
        assertThat(generated).doesNotContain(CR)
        assertThat(generated).isEqualTo(toLfLineEndings(resource))
    }

    @Test
    fun `license embedded in the dependency is written with LF line endings`() {
        buildOutputDir.resolve("embedded/LICENSE").apply {
            parentFile.mkdirs()
            writeBytes("Embedded license\r\nLine 2\r\n".toByteArray())
        }
        val module = ModuleData("org.example", "embedded", "1.0").apply {
            licenseFiles.add(LicenseFileData(listOf(LicenseFileDetails("embedded/LICENSE"))))
        }

        render(module)

        val generated = licensesDir.resolve("org.example.embedded-LICENSE.txt").readText()
        assertThat(generated).isEqualTo("Embedded license\nLine 2")
    }

    @Test
    fun `configured license override is written with LF line endings`() {
        val override = buildOutputDir.resolve("override-LICENSE.txt").apply {
            writeBytes("Override license\r\nLine 2\r\n".toByteArray())
        }
        val module = ModuleData("org.example", "overridden", "1.0")

        render(module, mapOf("org.example:overridden" to override))

        val generated = licensesDir.resolve("org.example.overridden-LICENSE.txt").readText()
        assertThat(generated).isEqualTo("Override license\nLine 2")
    }

    private fun render(
        module: ModuleData,
        overrides: Map<String, File> = emptyMap(),
    ) {
        val project = ProjectBuilder.builder().withProjectDir(buildOutputDir.resolve("project")).build()
        val renderer = AnalyzerLicensingPackagingRenderer(buildOutputDir.toPath(), project.provider { overrides })
        renderer.render(ProjectData(project, mutableSetOf(ConfigurationData("runtimeClasspath", mutableSetOf(module)))))
    }

    private fun resourceBytes(name: String): ByteArray =
        AnalyzerLicensingPackagingRenderer::class.java.getResourceAsStream(name)!!.use { it.readBytes() }

    companion object {
        private const val CR: Byte = 0x0D
    }
}
