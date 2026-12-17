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
import org.assertj.core.api.Assertions.assertThat
import org.gradle.api.logging.Logging
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class LicenseGenerationUtilsTest {
    private val logger = Logging.getLogger(LicenseGenerationUtilsTest::class.java)

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `directories with the same files are equal`() {
        val dir1 = createDirectory("dir1", mapOf("a.txt" to "A\n", "b.txt" to "B\n", "sub/c.txt" to "C\n"))
        val dir2 = createDirectory("dir2", mapOf("a.txt" to "A\n", "b.txt" to "B\n", "sub/c.txt" to "C\n"))

        assertThat(areDirectoriesEqual(dir1, dir2, logger)).isTrue()
    }

    /**
     * Each file is changed in turn, so the test does not depend on the order in which the files are walked.
     */
    @ParameterizedTest
    @ValueSource(strings = ["a.txt", "b.txt", "c.txt", "sub/d.txt"])
    fun `directories are not equal when any of the files differs`(changedFile: String) {
        val files = mapOf("a.txt" to "A\n", "b.txt" to "B\n", "c.txt" to "C\n", "sub/d.txt" to "D\n")
        val dir1 = createDirectory("dir1", files)
        val dir2 = createDirectory("dir2", files + (changedFile to "changed\n"))

        assertThat(areDirectoriesEqual(dir1, dir2, logger)).isFalse()
    }

    @Test
    fun `directories are not equal when the files differ only in size`() {
        val dir1 = createDirectory("dir1", mapOf("a.txt" to "A\n", "b.txt" to "B\n"))
        val dir2 = createDirectory("dir2", mapOf("a.txt" to "A\n", "b.txt" to "B\nB\n"))

        assertThat(areDirectoriesEqual(dir1, dir2, logger)).isFalse()
    }

    @Test
    fun `directories with different files are not equal`() {
        val dir1 = createDirectory("dir1", mapOf("a.txt" to "A\n", "b.txt" to "B\n"))
        val dir2 = createDirectory("dir2", mapOf("a.txt" to "A\n", "c.txt" to "B\n"))

        assertThat(areDirectoriesEqual(dir1, dir2, logger)).isFalse()
    }

    @Test
    fun `a missing directory is not equal to an existing one`() {
        val dir1 = createDirectory("dir1", mapOf("a.txt" to "A\n"))

        assertThat(areDirectoriesEqual(dir1, tempDir.resolve("missing"), logger)).isFalse()
    }

    @Test
    fun `directories with the same content and different line endings are equal`() {
        val dir1 = createDirectory("dir1", mapOf("a.txt" to "Line 1\nLine 2\n", "b.txt" to "Line 1\nLine 2"))
        val dir2 = createDirectory("dir2", mapOf("a.txt" to "Line 1\r\nLine 2\r\n", "b.txt" to "Line 1\r\nLine 2"))

        assertThat(areDirectoriesEqual(dir1, dir2, logger)).isTrue()
    }

    @Test
    fun `directories with different content and CRLF line endings are not equal`() {
        val dir1 = createDirectory("dir1", mapOf("a.txt" to "Line 1\nLine 2\n", "b.txt" to "Line 1\nLine 2\n"))
        val dir2 = createDirectory("dir2", mapOf("a.txt" to "Line 1\r\nLine 2\r\n", "b.txt" to "Line 1\r\nLine 3\r\n"))

        assertThat(areDirectoriesEqual(dir1, dir2, logger)).isFalse()
    }

    @Test
    fun `files with the same content and different line endings are equal`() {
        val lf = createFile("lf.txt", "Line 1\nLine 2\n")
        val crlf = createFile("crlf.txt", "Line 1\r\nLine 2\r\n")

        assertThat(areFilesEqual(lf, crlf, File("LICENSE.txt"), logger)).isTrue()
        assertThat(areFilesEqual(crlf, lf, File("LICENSE.txt"), logger)).isTrue()
    }

    @Test
    fun `files with different content are not equal`() {
        val file1 = createFile("file1.txt", "Line 1\nLine 2\n")
        val file2 = createFile("file2.txt", "Line 1\nLine 3\n")

        assertThat(areFilesEqual(file1, file2, File("LICENSE.txt"), logger)).isFalse()
    }

    @Test
    fun `a missing file is not equal to an existing one`() {
        val existing = createFile("existing.txt", "Line 1\n")
        val missing = tempDir.resolve("missing.txt")

        assertThat(areFilesEqual(existing, missing, File("LICENSE.txt"), logger)).isFalse()
        assertThat(areFilesEqual(missing, existing, File("LICENSE.txt"), logger)).isFalse()
        assertThat(areFilesEqual(missing, tempDir.resolve("also-missing.txt"), File("LICENSE.txt"), logger)).isFalse()
    }

    @Test
    fun `files that differ only in the trailing new line are not equal`() {
        val file1 = createFile("file1.txt", "Line 1\nLine 2\n")
        val file2 = createFile("file2.txt", "Line 1\nLine 2")

        assertThat(areFilesEqual(file1, file2, File("LICENSE.txt"), logger)).isFalse()
    }

    @Test
    fun `CRLF line endings are replaced with LF and the rest of the content is kept`() {
        val content = "Copyright © Ünïcode\r\nLine 2\rstill line 2\nLine 3\r\n".toByteArray(Charsets.UTF_8)

        val normalized = toLfLineEndings(content)

        assertThat(normalized.toString(Charsets.UTF_8)).isEqualTo("Copyright © Ünïcode\nLine 2\rstill line 2\nLine 3\n")
    }

    @Test
    fun `content without CRLF line endings is not changed`() {
        val content = byteArrayOf(0x00, 0x0A, 0x7F, 0x80.toByte(), 0xFF.toByte(), 0x0D)

        assertThat(toLfLineEndings(content)).isEqualTo(content)
    }

    private fun createDirectory(
        name: String,
        files: Map<String, String>,
    ): File {
        val dir = tempDir.resolve(name)
        files.forEach { (relativePath, content) ->
            val file = dir.resolve(relativePath)
            file.parentFile.mkdirs()
            file.writeBytes(content.toByteArray())
        }
        return dir
    }

    private fun createFile(
        name: String,
        content: String,
    ): File = tempDir.resolve(name).apply { writeBytes(content.toByteArray()) }
}
