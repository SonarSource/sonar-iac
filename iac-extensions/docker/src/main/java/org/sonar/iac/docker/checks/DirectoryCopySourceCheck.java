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
package org.sonar.iac.docker.checks;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.sonar.check.Rule;
import org.sonar.iac.common.api.checks.CheckContext;
import org.sonar.iac.docker.checks.utils.CheckUtils;
import org.sonar.iac.docker.checks.utils.MultiStageBuildInspector;
import org.sonar.iac.docker.symbols.ArgumentResolution;
import org.sonar.iac.docker.tree.api.AddInstruction;
import org.sonar.iac.docker.tree.api.Argument;
import org.sonar.iac.docker.tree.api.Body;
import org.sonar.iac.docker.tree.api.CopyInstruction;
import org.sonar.iac.docker.tree.api.DockerImage;
import org.sonar.iac.docker.tree.api.DockerTree;
import org.sonar.iac.docker.tree.api.Flag;

import static org.sonar.iac.docker.checks.utils.CheckUtils.ignoringHeredoc;
import static org.sonar.iac.docker.tree.TreeUtils.firstAncestorOfKind;

@Rule(key = "S6470")
public class DirectoryCopySourceCheck extends AbstractFinalImageCheck {

  private static final String MESSAGE_CURRENT_OR_ROOT = "%s recursively might inadvertently add sensitive data to the container. Make sure it is safe here.";
  private static final String MESSAGE_GLOBBING = "%s using a glob pattern might inadvertently add sensitive data to the container. Make sure it is safe here.";
  private static final Pattern WINDOWS_DRIVE_PATTERN = Pattern.compile("^[a-zA-Z]:$");

  @Override
  protected void initializeOnFinalImage() {
    registerOnFinalImage(AddInstruction.class, DirectoryCopySourceCheck::checkAdd);
    registerOnFinalImage(CopyInstruction.class, ignoringHeredoc(DirectoryCopySourceCheck::checkCopy));
  }

  /**
   * Besides the last stage and the stages it is built from, return the stages built {@code FROM scratch} whose whole filesystem
   * or top-level entries the final image copies. Such a stage holds only the files that its own instructions add, so these
   * instructions are analyzed instead of the {@code COPY --from} itself.
   * The stages are found with {@link MultiStageBuildInspector#resolveStageChain(DockerImage)}, which matches stage names
   * case-insensitively, as Docker does, and stops at a base image name that is not fully resolved.
   */
  @Override
  protected List<DockerImage> stagesInFinalImage(Body body) {
    Set<DockerImage> stages = new HashSet<>();
    body.dockerImages().stream()
      .filter(MultiStageBuildInspector::isLastStage)
      .forEach(lastStage -> stages.addAll(MultiStageBuildInspector.resolveStageChain(lastStage)));
    Deque<DockerImage> stagesToVisit = new ArrayDeque<>(stages);
    while (!stagesToVisit.isEmpty()) {
      for (DockerImage copiedStage : scratchStagesCopiedWhole(stagesToVisit.pop())) {
        if (stages.add(copiedStage)) {
          stagesToVisit.push(copiedStage);
        }
      }
    }
    return body.dockerImages().stream()
      .filter(stages::contains)
      .toList();
  }

  private static List<DockerImage> scratchStagesCopiedWhole(DockerImage stage) {
    return stage.instructions().stream()
      .filter(CopyInstruction.class::isInstance)
      .map(CopyInstruction.class::cast)
      .filter(DirectoryCopySourceCheck::hasSensitiveSource)
      .flatMap(copy -> scratchSourceStage(copy).stream())
      .flatMap(sourceStage -> MultiStageBuildInspector.resolveStageChain(sourceStage).stream())
      .toList();
  }

  private static boolean hasSensitiveSource(CopyInstruction copy) {
    return copy.srcs().stream()
      .map(ArgumentResolution::of)
      .filter(ArgumentResolution::isResolved)
      .anyMatch(resolution -> isSensitivePath(resolution.value()) != PathSensitivity.SAFE);
  }

  private static void checkAdd(CheckContext ctx, AddInstruction add) {
    for (Argument src : add.srcs()) {
      var resolution = ArgumentResolution.of(src);
      String path = resolution.value();
      if (resolution.isResolved() && !path.startsWith("http://") && !path.startsWith("https://")) {
        reportIfSensitive(ctx, src, isSensitivePath(path), "Adding files");
      }
    }
  }

  private static void checkCopy(CheckContext ctx, CopyInstruction copyInstruction) {
    if (fromOption(copyInstruction).isPresent() && !mayCopyUnselectedFiles(copyInstruction)) {
      return;
    }
    for (Argument src : copyInstruction.srcs()) {
      var resolution = ArgumentResolution.of(src);
      String path = resolution.value();
      if (resolution.isResolved()) {
        reportIfSensitive(ctx, src, isSensitivePath(path), "Copying");
      }
    }
  }

  /**
   * A {@code COPY --from} copies from another stage, an image or a named build context, whose source paths are resolved from
   * the root of its filesystem: {@code .} means {@code /}. Such a filesystem can hold any file, so the sources are checked,
   * unless the value of {@code --from} is missing or unresolved, or it refers to a stage built {@code FROM scratch}.
   * That stage holds only selected files, and its own instructions are checked instead, see {@link #stagesInFinalImage(Body)}.
   */
  private static boolean mayCopyUnselectedFiles(CopyInstruction copyInstruction) {
    return fromReference(copyInstruction).isPresent() && scratchSourceStage(copyInstruction).isEmpty();
  }

  private static Optional<DockerImage> scratchSourceStage(CopyInstruction copyInstruction) {
    return fromReference(copyInstruction)
      .flatMap(reference -> findStage(copyInstruction, reference))
      .filter(MultiStageBuildInspector::isBuiltFromScratch);
  }

  private static Optional<DockerImage> findStage(CopyInstruction copyInstruction, String reference) {
    return firstAncestorOfKind(copyInstruction, DockerTree.Kind.BODY)
      .flatMap(body -> MultiStageBuildInspector.findStage((Body) body, reference));
  }

  private static Optional<String> fromReference(CopyInstruction copyInstruction) {
    return fromOption(copyInstruction)
      .map(from -> ArgumentResolution.of(from.value()))
      .filter(ArgumentResolution::isResolved)
      .map(ArgumentResolution::value);
  }

  private static Optional<Flag> fromOption(CopyInstruction copyInstruction) {
    return CheckUtils.getParamByName(copyInstruction.options(), "from");
  }

  private static void reportIfSensitive(CheckContext ctx, Argument src, PathSensitivity sensitivity, String messagePrefix) {
    if (sensitivity == PathSensitivity.ROOT_OR_CURRENT) {
      ctx.reportIssue(src, String.format(MESSAGE_CURRENT_OR_ROOT, messagePrefix));
    } else if (sensitivity == PathSensitivity.TOP_LEVEL_GLOBBING) {
      ctx.reportIssue(src, String.format(MESSAGE_GLOBBING, messagePrefix));
    }
  }

  private enum PathSensitivity {
    SAFE, ROOT_OR_CURRENT, TOP_LEVEL_GLOBBING
  }

  /**
   * Indicate if a path is sensitive. A path is sensitive if any of the current condition is true :
   * <ul>
   * <li>if the provided path resolve to a root level or to the current directory</li>
   * <li>if the top level entry end with a wildcard and there is no level below</li>
   * </ul>
   * Examples of root level : '/' ; '/test/..' ; 'c:/' ; 'c:/test/..'
   * Examples of current level : '.' ; './test/..'
   * Examples of top level entry ending with wildcard and nothing behind : 'a*' ; './a*' ; '/a*' ; './test/../a*'
   */
  private static PathSensitivity isSensitivePath(String path) {
    String[] levels = normalize(path);
    if (levels.length == 0 || (levels.length == 1 && isRootOrCurrent(levels[0]))) {
      return PathSensitivity.ROOT_OR_CURRENT;
    }
    int topLevel = getLevelToCheckIndex(levels);
    if (levels[topLevel].endsWith("*") && levels.length == topLevel + 1) {
      return PathSensitivity.TOP_LEVEL_GLOBBING;
    }
    return PathSensitivity.SAFE;
  }

  private static boolean isRootOrCurrent(String level) {
    return (level.isEmpty() || ".".equals(level) || WINDOWS_DRIVE_PATTERN.matcher(level).find());
  }

  /**
   * Provide the index of the level that must be check in regard of if it is ending with a wildcard.
   * The purpose is to skip the first level if it corresponds to a root or current folder representation.
   * Examples :
   * - will return index 0 : test, test/test2
   * - will return index 1 : ./a, /a, c:/a
   */
  private static int getLevelToCheckIndex(String[] levels) {
    if (isRootOrCurrent(levels[0])) {
      return 1;
    }
    return 0;
  }

  static String[] normalize(String path) {
    Deque<String> levels = new ArrayDeque<>();
    for (String current : path.split("/")) {
      if ("..".equals(current) && !levels.isEmpty()) {
        levels.removeLast();
      } else if (current.isEmpty()) {
        if (levels.isEmpty()) {
          levels.add(current);
        }
      } else if (".".equals(current) && levels.isEmpty()) {
        levels.add(current);
      } else if (!".".equals(current)) {
        levels.add(current);
      }
    }
    return levels.toArray(new String[] {});
  }
}
