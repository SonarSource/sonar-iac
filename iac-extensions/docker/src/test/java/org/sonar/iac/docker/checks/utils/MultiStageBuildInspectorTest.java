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
package org.sonar.iac.docker.checks.utils;

import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.sonar.iac.docker.tree.api.Body;
import org.sonar.iac.docker.tree.api.DockerImage;
import org.sonar.iac.docker.tree.impl.AliasImpl;
import org.sonar.iac.docker.tree.impl.ArgumentImpl;
import org.sonar.iac.docker.tree.impl.BodyImpl;
import org.sonar.iac.docker.tree.impl.DockerImageImpl;
import org.sonar.iac.docker.tree.impl.FromInstructionImpl;
import org.sonar.iac.docker.tree.impl.LiteralImpl;
import org.sonar.iac.docker.tree.impl.SyntaxTokenImpl;

import static org.assertj.core.api.Assertions.assertThat;

class MultiStageBuildInspectorTest {

  @Test
  void shouldDetectLastStage() {
    var buildStage = createDockerImage("ubuntu:latest", "build");
    var finalStage = createDockerImage("build", "final");
    createBody(buildStage, finalStage); // Needed to set the parent

    assertThat(MultiStageBuildInspector.isLastStage(buildStage)).isFalse();
    assertThat(MultiStageBuildInspector.isLastStage(finalStage)).isTrue();
  }

  @Test
  void shouldDetectInstructionsInFinalImage() {
    var baseStage = createDockerImage("ubuntu:latest", "base");
    var buildStage = createDockerImage("base", "build");
    var otherStage = createDockerImage("build", "other");
    var finalStage = createDockerImage("build", "final");
    var body = createBody(buildStage, baseStage, otherStage, finalStage);
    var inspector = MultiStageBuildInspector.of(body);

    assertThat(inspector.isStageInFinalImage(baseStage)).isTrue();
    assertThat(inspector.isStageInFinalImage(buildStage)).isTrue();
    assertThat(inspector.isStageInFinalImage(otherStage)).isFalse();
    assertThat(inspector.isStageInFinalImage(finalStage)).isTrue();
  }

  @Test
  void shouldDetectInstructionsInFinalImageWithoutFinalAlias() {
    var buildStage = createDockerImage("ubuntu:latest", "build");
    var finalStage = createDockerImage("build", null);
    var body = createBody(buildStage, finalStage);
    var inspector = MultiStageBuildInspector.of(body);

    assertThat(inspector.isStageInFinalImage(buildStage)).isTrue();
    assertThat(inspector.isStageInFinalImage(finalStage)).isTrue();
  }

  @Test
  void shouldDetectInstructionsInFinalImageWithCircularDependencies() {
    var buildStage = createDockerImage("final", "build");
    var finalStage = createDockerImage("build", "final");
    var body = createBody(buildStage, finalStage);
    var inspector = MultiStageBuildInspector.of(body);

    assertThat(inspector.isStageInFinalImage(buildStage)).isTrue();
    assertThat(inspector.isStageInFinalImage(finalStage)).isTrue();
  }

  @Test
  void shouldResolveStageChainChildFirstWithCaseInsensitiveStageNames() {
    var baseStage = createDockerImage("ubuntu:latest", "Base");
    var buildStage = createDockerImage("base", "build");
    var otherStage = createDockerImage("ubuntu:latest", "other");
    var finalStage = createDockerImage("BUILD", null);
    createBody(baseStage, buildStage, otherStage, finalStage);

    assertThat(MultiStageBuildInspector.resolveStageChain(finalStage)).containsExactly(finalStage, buildStage, baseStage);
    assertThat(MultiStageBuildInspector.resolveStageChain(otherStage)).containsExactly(otherStage);
  }

  @Test
  void shouldResolveStageChainOfStageWithoutBody() {
    var stage = createDockerImage("scratch", "export");

    assertThat(MultiStageBuildInspector.resolveStageChain(stage)).containsExactly(stage);
    assertThat(MultiStageBuildInspector.isBuiltFromScratch(stage)).isTrue();
  }

  @Test
  void shouldDetectStagesBuiltFromScratch() {
    var scratchStage = createDockerImage("scratch", "export");
    var derivedStage = createDockerImage("export", "derived");
    var buildStage = createDockerImage("ubuntu:latest", "build");
    var finalStage = createDockerImage("build", null);
    createBody(scratchStage, derivedStage, buildStage, finalStage);

    assertThat(MultiStageBuildInspector.isBuiltFromScratch(scratchStage)).isTrue();
    assertThat(MultiStageBuildInspector.isBuiltFromScratch(derivedStage)).isTrue();
    assertThat(MultiStageBuildInspector.isBuiltFromScratch(buildStage)).isFalse();
    assertThat(MultiStageBuildInspector.isBuiltFromScratch(finalStage)).isFalse();
  }

  @Test
  void shouldNotDetectStageBuiltFromScratchWithCircularDependencies() {
    var buildStage = createDockerImage("final", "build");
    var finalStage = createDockerImage("build", "final");
    createBody(buildStage, finalStage);

    assertThat(MultiStageBuildInspector.resolveStageChain(finalStage)).containsExactly(finalStage, buildStage);
    assertThat(MultiStageBuildInspector.isBuiltFromScratch(finalStage)).isFalse();
  }

  @Test
  void shouldFindStageByIndexOrCaseInsensitiveName() {
    var buildStage = createDockerImage("ubuntu:latest", "build");
    var finalStage = createDockerImage("build", null);
    var body = createBody(buildStage, finalStage);

    assertThat(MultiStageBuildInspector.findStage(body, "0")).contains(buildStage);
    assertThat(MultiStageBuildInspector.findStage(body, "1")).contains(finalStage);
    assertThat(MultiStageBuildInspector.findStage(body, "BUILD")).contains(buildStage);
  }

  @Test
  void shouldNotFindStageForImageOrIndexOutOfRange() {
    var buildStage = createDockerImage("ubuntu:latest", "build");
    var body = createBody(buildStage);

    assertThat(MultiStageBuildInspector.findStage(body, "1")).isEmpty();
    assertThat(MultiStageBuildInspector.findStage(body, "ubuntu:latest")).isEmpty();
  }

  private Body createBody(DockerImage... dockerImages) {
    var body = new BodyImpl(List.of(), List.of(dockerImages));
    Arrays.stream(dockerImages).forEach(dockerImage -> dockerImage.setParent(body));
    return body;
  }

  private static DockerImage createDockerImage(String imageName, @Nullable String aliasName) {
    var imageArgument = new ArgumentImpl(List.of(new LiteralImpl(new SyntaxTokenImpl(imageName, null, null))));
    var alias = aliasName != null ? new AliasImpl(null, new SyntaxTokenImpl(aliasName, null, null)) : null;
    var fromInstruction = new FromInstructionImpl(null, null, imageArgument, alias);
    return new DockerImageImpl(fromInstruction, List.of());
  }
}
