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
import java.io.IOException
import org.gradle.api.GradleException
import org.gradle.api.logging.Logger

/**
 * Compares two directories recursively to check for equality.
 * Two directories are considered equal if they have the exact same
 * directory structure and all corresponding files have identical content.
 * File content is compared with [areFilesEqual], so CRLF and LF line endings are considered equal.
 * All files are compared, so every mismatching file is logged.
 *
 * @param dir1 The first directory.
 * @param dir2 The second directory.
 * @return `true` if the directories are equal, `false` otherwise.
 */
fun areDirectoriesEqual(
    dir1: File,
    dir2: File,
    logger: Logger,
): Boolean {
    if (!dir1.isDirectory || !dir2.isDirectory) {
        logger.warn("One or both paths are not directories.")
        return false
    }
    logger.lifecycle("Comparing directories: ${dir1.name} and ${dir2.name}")

    try {
        // 1. Walk both directory trees and map files by their relative path
        val files1 = dir1.walk()
            .filter { it.isFile }
            .associateBy { it.relativeTo(dir1) }

        val files2 = dir2.walk()
            .filter { it.isFile }
            .associateBy { it.relativeTo(dir2) }

        // 2. Compare the directory structure (based on file paths)
        if (files1.keys != files2.keys) {
            logger.warn("Directory structures do not match.")
            logger.warn("Files only in ${dir1.name}: ${files1.keys - files2.keys}")
            logger.warn("Files only in ${dir2.name}: ${files2.keys - files1.keys}")
            return false
        }

        // 3. Compare the content of each matching file. Do not stop at the first mismatch, to log all of them.
        val mismatchingFiles = files1.keys.sorted().filterNot { relativePath ->
            areFilesEqual(files1.getValue(relativePath), files2.getValue(relativePath), relativePath, logger)
        }
        return mismatchingFiles.isEmpty()
    } catch (e: IOException) {
        logger.error("An error occurred during comparison: ${e.message}")
        return false
    }
}

/**
 * Compares the content of two files, ignoring the difference between CRLF and LF line endings.
 * Generated license files always use LF line endings, but Git can check out the committed ones with CRLF
 * line endings on Windows (for example, with `* text=auto` in `.gitattributes`).
 * Returns `false` when one of the files does not exist, so callers can report it as a validation failure.
 */
fun areFilesEqual(
    file1: File,
    file2: File,
    relativePath: File,
    logger: Logger,
): Boolean {
    val missingFiles = listOf(file1, file2).filterNot { it.isFile }
    if (missingFiles.isNotEmpty()) {
        logger.warn("File missing: $relativePath (${missingFiles.joinToString { it.path }})")
        return false
    }
    val content1 = toLfLineEndings(file1.readBytes())
    val content2 = toLfLineEndings(file2.readBytes())
    if (!content1.contentEquals(content2)) {
        logger.warn("File content mismatch: $relativePath")
        return false
    }
    return true
}

/**
 * Replaces all CRLF line endings with LF.
 * The bytes are decoded with ISO-8859-1, which maps every byte to exactly one character,
 * so the content is not changed for any encoding, except for the line endings.
 */
internal fun toLfLineEndings(content: ByteArray): ByteArray =
    String(content, Charsets.ISO_8859_1)
        .replace("\r\n", "\n")
        .toByteArray(Charsets.ISO_8859_1)

fun copyDirectory(
    sourceDir: File,
    destinationDir: File,
    logger: Logger,
) {
    val errors = mutableListOf<String>()

    destinationDir.deleteRecursively()
    sourceDir.copyRecursively(
        target = destinationDir,
        overwrite = true,
        onError = { file, exception ->
            logger.warn("Failed to copy $file: ${exception.message}")
            errors.add(file.name)
            OnErrorAction.SKIP // Skip this file and continue
        }
    )

    if (errors.isEmpty()) {
        logger.lifecycle("Directory ${sourceDir.absolutePath} copied successfully to ${destinationDir.absolutePath}")
    } else {
        throw GradleException("Failed to copy ${errors.size} files.")
    }
}
