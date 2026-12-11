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

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.sonar.check.Rule;
import org.sonar.check.RuleProperty;
import org.sonar.iac.common.api.checks.CheckContext;
import org.sonar.iac.common.api.checks.IacCheck;
import org.sonar.iac.common.api.checks.InitContext;
import org.sonar.iac.common.checks.ContainerImageUser;
import org.sonar.iac.common.checks.DockerImageReference;
import org.sonar.iac.docker.checks.utils.MultiStageBuildInspector;
import org.sonar.iac.docker.symbols.ArgumentResolution;
import org.sonar.iac.docker.tree.TreeUtils;
import org.sonar.iac.docker.tree.api.Argument;
import org.sonar.iac.docker.tree.api.ArgumentList;
import org.sonar.iac.docker.tree.api.CmdInstruction;
import org.sonar.iac.docker.tree.api.CodeInstruction;
import org.sonar.iac.docker.tree.api.DockerImage;
import org.sonar.iac.docker.tree.api.EntrypointInstruction;
import org.sonar.iac.docker.tree.api.ExpandableStringCharacters;
import org.sonar.iac.docker.tree.api.ExpandableStringLiteral;
import org.sonar.iac.docker.tree.api.Expression;
import org.sonar.iac.docker.tree.api.FromInstruction;
import org.sonar.iac.docker.tree.api.Instruction;
import org.sonar.iac.docker.tree.api.Literal;
import org.sonar.iac.docker.tree.api.OnBuildInstruction;
import org.sonar.iac.docker.tree.api.RunInstruction;
import org.sonar.iac.docker.tree.api.ShellCode;
import org.sonar.iac.docker.tree.api.UserInstruction;
import org.sonar.iac.docker.tree.api.Variable;

@Rule(key = "S6471")
public class PrivilegedUserCheck implements IacCheck {

  // Commands whose invocation in a RUN signals the dockerfile drops privileges later (or sets up a separate user).
  private static final Set<String> PRIVILEGE_DROP_COMMANDS = Set.of("gosu", "su-exec", "useradd", "adduser", "setpriv");

  private static final Pattern SHELL_SEGMENT_SEPARATOR = Pattern.compile("[;&|\\n]");

  private static final String COMPOUND_COMMAND_PREFIX = "(?:(?:then|do|else|\\{)\\s++|\\(\\s*+)?";
  private static final String BUILTIN_PREFIX = "(?:(?:exec|command)\\s++)?";
  private static final String ABSOLUTE_PATH_PREFIX = "(?:/(?:[\\w.-]++/)*+)?";

  // shortcut: only simple prefixes and unquoted paths; use shell parsing if broader syntax is needed.
  private static final Pattern SEGMENT_INVOKES_PRIVILEGE_DROP = Pattern.compile(
    "\\s*+" + COMPOUND_COMMAND_PREFIX + BUILTIN_PREFIX + ABSOLUTE_PATH_PREFIX
      + "(?:" + String.join("|", PRIVILEGE_DROP_COMMANDS) + ")(?=[\\s;&|()<>]|$)");

  // Bare interpreters/shells that, when launched without a script argument, run interactively.
  private static final Set<String> INTERACTIVE_REPL_COMMANDS = Set.of(
    "bash", "sh", "zsh", "pwsh", "ash", "node", "ruby", "irb", "R", "ipython", "php");

  // python, python2, python3, python3.11, python3.11.4 — all interactive when launched bare.
  private static final Pattern PYTHON_BINARY_PATTERN = Pattern.compile("python\\d*+(?:\\.\\d++)*+");

  // Shell metacharacters that mean a CMD shell-form isn't a bare REPL launch.
  private static final Pattern CMD_SHELL_METACHARACTERS = Pattern.compile("[;&|<>$`]");

  private static final String MESSAGE_SCRATCH = "Scratch images run as \"root\" by default. Make sure it is safe here.";
  private static final String MESSAGE_UNSAFE_DEFAULT_ROOT = "The \"%s\" image runs with \"root\" as the default user. Make sure it is safe here.";
  private static final String MESSAGE_MICROSOFT_DEFAULT_ROOT = "This image runs with \"root\" or \"containerAdministrator\" as the default user. Make sure it is safe here.";
  private static final String MESSAGE_OTHER_IMAGE = "This image might run with \"root\" as the default user. Make sure it is safe here.";
  private static final String MESSAGE_ROOT_USER = "Setting the default user as \"%s\" might unnecessarily make the application unsafe. Make sure it is safe here.";

  @RuleProperty(
    key = "safeImages",
    description = "Comma separated list of safe images (no default root user). An entry with a tag or digest matches only that tag or digest.",
    defaultValue = "")
  public String safeImages = "";

  @Nullable
  private Set<DockerImageReference> safeImagesSet;

  private Set<DockerImageReference> userSafeImages() {
    if (safeImagesSet == null) {
      safeImagesSet = ContainerImageUser.parseSafeImages(safeImages);
    }
    return safeImagesSet;
  }

  @Override
  public void initialize(InitContext init) {
    init.register(DockerImage.class, this::handle);
  }

  private void handle(CheckContext ctx, DockerImage dockerImage) {
    if (!MultiStageBuildInspector.isLastStage(dockerImage)) {
      return;
    }

    // A `FROM <stage>` inherits the base stage's USER, so the effective user of the final image can be set in an ancestor stage.
    // Walk the inheritance chain from the final stage down to the real base image it ultimately builds on to resolve it.
    List<DockerImage> stageChain = MultiStageBuildInspector.resolveStageChain(dockerImage);
    effectiveUser(stageChain).ifPresentOrElse(
      lastUserInstruction -> checkLastUserInstruction(ctx, lastUserInstruction),
      () -> {
        if (!chainIsRootByDesign(stageChain)) {
          checkLastImageName(ctx, stageChain);
        }
      });
  }

  // The nearest USER wins: a child stage's USER overrides an inherited one, so search child-first.
  private static Optional<UserInstruction> effectiveUser(List<DockerImage> stageChain) {
    return stageChain.stream()
      .map(PrivilegedUserCheck::getLastUser)
      .filter(Optional::isPresent)
      .map(Optional::get)
      .findFirst();
  }

  private static void checkLastUserInstruction(CheckContext ctx, UserInstruction userInstruction) {
    if (userInstruction.arguments().size() != 1) {
      return;
    }
    Argument user = userInstruction.arguments().get(0);
    var resolution = ArgumentResolution.of(user);
    String resolvedValue = resolution.value();
    // USER can be specified as user:group; extract only the user part for the privilege check
    int colonIndex = resolvedValue.indexOf(':');
    String userName = colonIndex >= 0 ? resolvedValue.substring(0, colonIndex) : resolvedValue;
    if (isGroupWithoutUser(user, resolution)) {
      // A group without a user (:1000) runs as root: Docker replaces the user of the image and leaves the user id at 0
      ctx.reportIssue(userInstruction, String.format(MESSAGE_ROOT_USER, "root"));
    } else if (ContainerImageUser.isPrivilegedUser(userName)) {
      ctx.reportIssue(userInstruction, String.format(MESSAGE_ROOT_USER, userName));
    }
  }

  // An unresolved variable adds nothing to the resolved value, so an unresolved ${UID}:${GID} also starts with a colon.
  // Only a resolved value or a colon written first in the source is a group without a user.
  private static boolean isGroupWithoutUser(Argument user, ArgumentResolution resolution) {
    return resolution.value().startsWith(":") && (resolution.isResolved() || startsWithColon(user.expressions()));
  }

  private static boolean startsWithColon(List<Expression> expressions) {
    if (expressions.isEmpty()) {
      return false;
    }
    var first = expressions.get(0);
    if (first instanceof ExpandableStringLiteral quoted) {
      return startsWithColon(quoted.expressions());
    }
    return (first instanceof Literal literal && literal.value().startsWith(":"))
      || (first instanceof ExpandableStringCharacters characters && characters.value().startsWith(":"));
  }

  // The message is classified from the real base image, but reported on the final stage's FROM (the two coincide for a
  // single-stage build): that FROM is where a USER instruction must be added to fix the effective user.
  private void checkLastImageName(CheckContext ctx, List<DockerImage> stageChain) {
    FromInstruction reportLocation = stageChain.get(0).from();
    FromInstruction baseImage = stageChain.get(stageChain.size() - 1).from();
    ArgumentResolution resolvedImage = ArgumentResolution.of(baseImage.image());
    if (resolvedImage.isUnresolved()) {
      return;
    }
    Optional<DockerImageReference> parsedImage = DockerImageReference.parse(resolvedImage.value());
    if (parsedImage.isEmpty()) {
      return;
    }
    DockerImageReference image = parsedImage.get();
    String imageName = image.withoutTagOrDigest();

    var command = imageEntrypointCommand(stageChain);
    var firstCommandArgument = command.flatMap(tokens -> tokens.stream().findFirst()).orElse(null);
    var message = switch (ContainerImageUser.classify(image, userSafeImages(), command.isPresent(), firstCommandArgument)) {
      case SCRATCH -> MESSAGE_SCRATCH;
      case ROOT -> String.format(MESSAGE_UNSAFE_DEFAULT_ROOT, imageName);
      case MICROSOFT_ADMINISTRATOR -> MESSAGE_MICROSOFT_DEFAULT_ROOT;
      case UNKNOWN -> MESSAGE_OTHER_IMAGE;
      // Known non-root images need no finding, nor images whose platform assigns the user: the Dockerfile builds for that platform.
      case NON_ROOT, PLATFORM_ASSIGNED -> null;
    };
    if (message != null) {
      ctx.reportIssue(reportLocation, message);
    }
  }

  // The first argument the base image entrypoint receives: empty when a stage replaces the entrypoint or the argument is no command name,
  // an empty list when no CMD replaces the image's own. The nearest CMD wins, as for USER.
  // A shell-form CMD starts with /bin/sh, so the entrypoint never sees the server command.
  private static Optional<List<String>> imageEntrypointCommand(List<DockerImage> stageChain) {
    if (stageChain.stream().flatMap(stage -> stage.instructions().stream()).anyMatch(EntrypointInstruction.class::isInstance)) {
      return Optional.empty();
    }
    for (DockerImage stage : stageChain) {
      var lastCmd = lastTopLevel(stage, CmdInstruction.class);
      if (lastCmd.isPresent()) {
        return lastCmd.get().code() instanceof ArgumentList arguments && !arguments.arguments().isEmpty()
          ? commandName(arguments.arguments().get(0)).map(List::of)
          : Optional.empty();
      }
    }
    return Optional.of(List.of());
  }

  // Docker passes variables in an exec-form CMD literally, even ones an ENV defines, so an argument with a variable names no command.
  private static Optional<String> commandName(Argument argument) {
    if (TreeUtils.firstDescendant(argument, Variable.class).isPresent()) {
      return Optional.empty();
    }
    var resolution = ArgumentResolution.of(argument);
    return resolution.isUnresolved() ? Optional.empty() : Optional.of(resolution.value());
  }

  private static boolean chainIsRootByDesign(List<DockerImage> stageChain) {
    // The effective launch (an interactive REPL) is a property of the final image; an ancestor's
    // CMD/ENTRYPOINT is overridden downstream, so it must not silence the base-image warning.
    // Setup signals (ONBUILD, useradd/gosu) persist through the chain via inherited layers.
    return lastLaunchIsInteractiveShell(stageChain.get(0))
      || stageChain.stream().anyMatch(PrivilegedUserCheck::hasRootByDesignSetup);
  }

  private static boolean hasRootByDesignSetup(DockerImage image) {
    return TreeUtils.firstDescendant(image, OnBuildInstruction.class).isPresent()
      || image.instructions().stream()
        .filter(RunInstruction.class::isInstance)
        .map(RunInstruction.class::cast)
        .anyMatch(PrivilegedUserCheck::runHasPrivilegeDropCommand);
  }

  private static boolean runHasPrivilegeDropCommand(RunInstruction run) {
    var code = run.code();
    if (code instanceof ArgumentList argumentList) {
      return resolveArguments(argumentList)
        .filter(tokens -> !tokens.isEmpty())
        .map(tokens -> PRIVILEGE_DROP_COMMANDS.contains(basename(tokens.get(0))))
        .orElse(false);
    }
    if (code instanceof ShellCode<?> shellCode) {
      // originalSourceCode is null in Community edition; without it we can't classify the body.
      var source = shellCode.originalSourceCode();
      return source != null && shellSourceInvokesPrivilegeDrop(source);
    }
    return false;
  }

  private static boolean shellSourceInvokesPrivilegeDrop(String source) {
    if (segmentInvokesPrivilegeDrop(source, 0)) {
      return true;
    }
    var matcher = SHELL_SEGMENT_SEPARATOR.matcher(source);
    while (matcher.find()) {
      if (segmentInvokesPrivilegeDrop(source, matcher.end())) {
        return true;
      }
    }
    return false;
  }

  private static boolean segmentInvokesPrivilegeDrop(String source, int from) {
    return SEGMENT_INVOKES_PRIVILEGE_DROP.matcher(source).region(from, source.length()).lookingAt();
  }

  private static boolean lastLaunchIsInteractiveShell(DockerImage image) {
    // Docker semantics: when both ENTRYPOINT and CMD are set, the image runs ENTRYPOINT
    // with CMD as default args. Otherwise the lone instruction is the launch.
    CmdInstruction lastCmd = lastTopLevel(image, CmdInstruction.class).orElse(null);
    EntrypointInstruction lastEntrypoint = lastTopLevel(image, EntrypointInstruction.class).orElse(null);
    if (lastEntrypoint == null && lastCmd == null) {
      return false;
    }
    if (tokensInteractive(resolveLaunchTokens(lastEntrypoint, lastCmd).orElse(null))) {
      return true;
    }
    // Wrapper-script ENTRYPOINTs (e.g. docker-entrypoint.sh) commonly end with `exec "$@"`, so the effective process is the CMD.
    // When the entrypoint binary isn't a shell we recognize, fall back to inspecting CMD alone.
    if (lastEntrypoint != null && lastCmd != null) {
      return tokensInteractive(resolveCodeTokens(lastCmd).orElse(null));
    }
    return false;
  }

  private static boolean tokensInteractive(@Nullable List<String> tokens) {
    return tokens != null && !tokens.isEmpty() && tokensLaunchInteractiveShell(tokens);
  }

  private static Optional<List<String>> resolveLaunchTokens(@Nullable EntrypointInstruction entrypoint, @Nullable CmdInstruction cmd) {
    if (entrypoint == null) {
      return resolveCodeTokens(cmd);
    }
    var entrypointTokens = resolveCodeTokens(entrypoint);
    if (entrypointTokens.isEmpty() || cmd == null) {
      return entrypointTokens;
    }
    var cmdTokens = resolveCodeTokens(cmd);
    if (cmdTokens.isEmpty()) {
      return Optional.empty();
    }
    var combined = new ArrayList<String>(entrypointTokens.get().size() + cmdTokens.get().size());
    combined.addAll(entrypointTokens.get());
    combined.addAll(cmdTokens.get());
    return Optional.of(combined);
  }

  private static boolean tokensLaunchInteractiveShell(List<String> tokens) {
    var binary = basename(tokens.get(0));
    if (!isInteractiveBinary(binary)) {
      return false;
    }
    var tail = tokens.subList(1, tokens.size());
    // A non-flag positional means CMD is running a script/expression, not a bare REPL.
    if (!tail.stream().allMatch(t -> t.startsWith("-"))) {
      return false;
    }
    // php only runs interactively with -a / --interactive.
    return !"php".equals(binary) || tail.contains("-a") || tail.contains("--interactive");
  }

  private static Optional<List<String>> resolveCodeTokens(@Nullable CodeInstruction instruction) {
    if (instruction == null) {
      return Optional.empty();
    }
    var code = instruction.code();
    if (code instanceof ArgumentList argumentList) {
      return resolveArguments(argumentList);
    }
    if (code instanceof ShellCode<?> shellCode) {
      var source = shellCode.originalSourceCode();
      if (source == null) {
        return Optional.empty();
      }
      var trimmed = source.trim();
      if (trimmed.isEmpty() || CMD_SHELL_METACHARACTERS.matcher(trimmed).find()) {
        return Optional.empty();
      }
      return Optional.of(List.of(trimmed.split("\\s+")));
    }
    return Optional.empty();
  }

  private static Optional<List<String>> resolveArguments(ArgumentList argumentList) {
    var values = new ArrayList<String>(argumentList.arguments().size());
    for (Argument arg : argumentList.arguments()) {
      var resolution = ArgumentResolution.of(arg);
      if (resolution.isUnresolved()) {
        return Optional.empty();
      }
      values.add(resolution.value());
    }
    return Optional.of(values);
  }

  private static boolean isInteractiveBinary(String name) {
    return INTERACTIVE_REPL_COMMANDS.contains(name) || PYTHON_BINARY_PATTERN.matcher(name).matches();
  }

  private static String basename(String path) {
    // Only strip absolute paths; a relative `./bash` typically means a local script, not the shell.
    if (!path.startsWith("/")) {
      return path;
    }
    return path.substring(path.lastIndexOf('/') + 1);
  }

  private static Optional<UserInstruction> getLastUser(DockerImage dockerImage) {
    return TreeUtils.lastDescendant(dockerImage, UserInstruction.class::isInstance)
      .map(UserInstruction.class::cast);
  }

  // Only top-level instructions launch the image: a CMD nested in HEALTHCHECK is the health probe.
  private static <T extends Instruction> Optional<T> lastTopLevel(DockerImage image, Class<T> type) {
    return image.instructions().stream()
      .filter(type::isInstance)
      .map(type::cast)
      .reduce((first, second) -> second);
  }

}
