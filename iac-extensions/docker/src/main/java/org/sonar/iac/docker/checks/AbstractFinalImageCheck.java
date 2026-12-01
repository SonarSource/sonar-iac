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

import java.util.List;
import java.util.function.BiConsumer;
import org.sonar.iac.common.api.checks.CheckContext;
import org.sonar.iac.common.api.checks.IacCheck;
import org.sonar.iac.common.api.checks.InitContext;
import org.sonar.iac.common.api.tree.Tree;
import org.sonar.iac.common.extension.visitors.TreeContext;
import org.sonar.iac.common.extension.visitors.TreeVisitor;
import org.sonar.iac.docker.checks.utils.MultiStageBuildInspector;
import org.sonar.iac.docker.tree.api.Body;
import org.sonar.iac.docker.tree.api.DockerImage;

public abstract class AbstractFinalImageCheck implements IacCheck {

  private final TreeVisitor<FinalImageContext> finalImageVisitors = new TreeVisitor<>();

  @Override
  public void initialize(InitContext init) {
    init.register(Body.class, this::processBody);
    initializeOnFinalImage();
  }

  protected abstract void initializeOnFinalImage();

  /**
   * Return the stages whose instructions are analyzed as part of the final image, in file order:
   * the last stage and the stages it is built from with {@code FROM}.
   */
  protected List<DockerImage> stagesInFinalImage(Body body) {
    var multiStageBuildInspector = MultiStageBuildInspector.of(body);
    return body.dockerImages().stream()
      .filter(multiStageBuildInspector::isStageInFinalImage)
      .toList();
  }

  protected <T extends Tree> void registerOnFinalImage(Class<T> cls, BiConsumer<CheckContext, T> consumer) {
    finalImageVisitors.register(cls, (ctx, node) -> consumer.accept(ctx.checkContext, node));
  }

  private void processBody(CheckContext checkContext, Body body) {
    var finalImageContext = new FinalImageContext(checkContext);
    stagesInFinalImage(body).forEach(stage -> finalImageVisitors.scan(finalImageContext, stage));
  }

  static class FinalImageContext extends TreeContext {
    public final CheckContext checkContext;

    public FinalImageContext(CheckContext checkContext) {
      this.checkContext = checkContext;
    }
  }
}
