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
package org.sonar.iac.helm.utils;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.Properties;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.sonar.iac.helm.HelmEvaluator;

public final class ExecutableHelper {
  private static final int BUFFER_SIZE = 8192;
  /**
   * Must exceed the Go {@code maxRenderedOutputBytes} (64 MiB), because the process output also contains the serialized AST
   * and the Protobuf framing on top of the rendered template.
   */
  static final int MAX_PROCESS_OUTPUT_BYTES = 2 * 64 * 1024 * 1024;
  private static final Logger LOG = LoggerFactory.getLogger(ExecutableHelper.class);
  static final String VERSION_RESOURCE = "org/sonar/iac/helm/sonar-helm-for-iac.properties";

  private ExecutableHelper() {
  }

  /**
   * It extracts the binary executable from JAR file to {@code workDir}.
   *
   * @param workDir Working directory where executable needs to be extracted
   * @param executable The executable filename what needs to be extracted
   * @return The executable absolute path
   * @throws IOException If any IO Error
   */
  public static String extractFromClasspath(File workDir, String executable) throws IOException {
    byte[] executableData = getBytesFromResource(executable);
    var destination = new File(workDir, executable);
    if (!fileContentMatches(destination, executableData)) {
      Files.write(destination.toPath(), executableData);
      // The Zip compression doesn't preserve the executable flag, so it needs to be set after extraction
      makeExecutable(destination.toPath());
    }
    return destination.getAbsolutePath();
  }

  /**
   * @return whether the plugin JAR holds {@code executable}: a plugin packaged as a ZIP holds the executables in its static
   *   resources instead
   */
  public static boolean isOnClasspath(String executable) {
    return ExecutableHelper.class.getClassLoader().getResource(executable) != null;
  }

  /**
   * Lets the owner execute {@code file}. On Windows, every file can be executed already.
   */
  public static void makeExecutable(Path file) throws IOException {
    if (!System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("windows")) {
      var permissions = Files.getPosixFilePermissions(file);
      permissions.add(PosixFilePermission.OWNER_EXECUTE);
      Files.setPosixFilePermissions(file, permissions);
    }
  }

  /**
   * @return the version of the plugin, which names the archives of the executables in the static resources of the plugin ZIP,
   *   or empty if the build did not write it
   */
  public static Optional<String> pluginVersion() {
    try (InputStream in = ExecutableHelper.class.getClassLoader().getResourceAsStream(VERSION_RESOURCE)) {
      return readPluginVersion(in);
    } catch (IOException e) {
      LOG.debug("Cannot read {}", VERSION_RESOURCE, e);
      return Optional.empty();
    }
  }

  static Optional<String> readPluginVersion(@Nullable InputStream in) throws IOException {
    if (in == null) {
      return Optional.empty();
    }
    var properties = new Properties();
    properties.load(in);
    return Optional.ofNullable(properties.getProperty("version"))
      .map(String::strip)
      // Not expanded by the build
      .filter(version -> !version.isEmpty() && !version.contains("${"));
  }

  public static void readProcessErrorOutput(Process process) {
    try (var errorOutput = process.getErrorStream()) {
      var bufferedReader = new BufferedReader(new InputStreamReader(errorOutput, StandardCharsets.UTF_8));
      String line;
      while ((line = bufferedReader.readLine()) != null) {
        LOG.debug("[{}] {}", HelmEvaluator.HELM_FOR_IAC_EXECUTABLE, line);
      }
    } catch (IOException e) {
      LOG.debug("Error reading process error output for {}", HelmEvaluator.HELM_FOR_IAC_EXECUTABLE, e);
    }
  }

  /**
   * @return the bytes written by the process, or an empty array if they could not be read. Callers treat both an
   *   unreadable and an empty output as a failed evaluation, so no distinction is made between them.
   */
  public static byte[] readProcessOutput(Process process) {
    return readProcessOutput(process, MAX_PROCESS_OUTPUT_BYTES);
  }

  static byte[] readProcessOutput(Process process, int maxBytes) {
    try (var output = process.getInputStream()) {
      var bytes = output.readNBytes(maxBytes + 1);
      if (bytes.length > maxBytes) {
        LOG.warn("Output of {} exceeds the maximum allowed size of {} bytes", HelmEvaluator.HELM_FOR_IAC_EXECUTABLE, maxBytes);
        process.destroy();
        return new byte[0];
      }
      return bytes;
    } catch (IOException e) {
      LOG.debug("Error reading process output for {}", HelmEvaluator.HELM_FOR_IAC_EXECUTABLE, e);
      return new byte[0];
    }
  }

  /**
   * It can be true if the executable is not cleaned up properly from another scan
   */
  static boolean fileContentMatches(File destination, byte[] expectedContent) throws IOException {
    if (!destination.exists()) {
      return false;
    }
    byte[] actualContent = Files.readAllBytes(destination.toPath());
    return Arrays.equals(actualContent, expectedContent);
  }

  static byte[] getBytesFromResource(String executable) throws IOException {
    var out = new ByteArrayOutputStream();
    // For an unknown reason, accessing resource via `Thread.currentThread().getContextClassLoader()` does not find it
    try (InputStream in = ExecutableHelper.class.getClassLoader().getResourceAsStream(executable)) {
      if (in == null) {
        throw new IllegalStateException(executable + " binary not found on class path");
      }
      copy(in, out);
    }
    return out.toByteArray();
  }

  private static void copy(InputStream in, OutputStream out) throws IOException {
    var buffer = new byte[BUFFER_SIZE];
    int read;
    while ((read = in.read(buffer)) >= 0) {
      out.write(buffer, 0, read);
    }
  }
}
