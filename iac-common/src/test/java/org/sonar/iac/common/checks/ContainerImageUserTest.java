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
package org.sonar.iac.common.checks;

import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class ContainerImageUserTest {

  @ParameterizedTest
  @CsvSource({
    "alpine, ROOT",
    "swift, ROOT",
    "scratch, SCRATCH",
    "mcr.microsoft.com/windows/servercore:ltsc2022, MICROSOFT_ADMINISTRATOR",
    "mcr.microsoft.com/dotnet/runtime:8.0-jammy-chiseled, NON_ROOT",
    "gcr.io/distroless/static-debian12:debug-nonroot, NON_ROOT",
    "gcr.io/distroless/static-debian12:latest, UNKNOWN",
    "bitnami/postgresql:17, NON_ROOT",
    "cgr.dev/chainguard/nginx:latest, NON_ROOT",
    "cgr.dev/chainguard/wolfi-base:latest, UNKNOWN",
    "cgr.dev/other/nginx:latest, UNKNOWN",
    "example.invalid/app:1, UNKNOWN",
    "public.ecr.aws/lambda/python:3.12, UNKNOWN",
    "docker.io/library/alpine:3, ROOT",
    "index.docker.io/alpine, ROOT",
    "library/alpine, ROOT",
    "docker.io/bitnami/postgresql:17, NON_ROOT",
    "docker.io/nginxinc/nginx-unprivileged, NON_ROOT",
    "docker.io/library/scratch, SCRATCH",
    "example.invalid/library/alpine, UNKNOWN",
    "docker.io:5000/bitnami/app, UNKNOWN",
    "docker.io:5000/alpine, UNKNOWN",
    "gcr.io:443/distroless/static-debian12:nonroot, NON_ROOT"
  })
  void shouldPreserveDefaultUserClassification(String name, ContainerImageUser.DefaultUser expected) {
    assertThat(ContainerImageUser.classify(DockerImageReference.parse(name).orElseThrow(), Set.of())).isEqualTo(expected);
  }

  @ParameterizedTest
  @CsvSource({
    "alpine:3, alpine",
    "docker.io/library/alpine, alpine",
    "alpine:3, docker.io/library/alpine:3",
    "alpine:3@sha256:aaaa, alpine:3",
    "alpine@sha256:aaaa, alpine@sha256:aaaa",
    "alpine, alpine:latest",
    "mcr.microsoft.com/windows/servercore:ltsc2022, mcr.microsoft.com/windows/servercore"
  })
  void shouldLetConfiguredSafeImagesWinOverBuiltInRules(String image, String safeImages) {
    assertThat(ContainerImageUser.classify(DockerImageReference.parse(image).orElseThrow(), ContainerImageUser.parseSafeImages(safeImages)))
      .isEqualTo(ContainerImageUser.DefaultUser.NON_ROOT);
  }

  @Test
  void shouldKeepScratchRootDespiteConfiguredSafeImages() {
    assertThat(ContainerImageUser.classify(DockerImageReference.parse("scratch").orElseThrow(), ContainerImageUser.parseSafeImages("scratch")))
      .isEqualTo(ContainerImageUser.DefaultUser.SCRATCH);
  }

  @ParameterizedTest
  @CsvSource({
    "alpine, alpine:3",
    "alpine:3.20, alpine:3",
    "alpine@sha256:bbbb, alpine@sha256:aaaa",
    "alpine@sha256:aaaa, alpine:latest"
  })
  void shouldMatchOnlyTheTagOrDigestOfAConfiguredSafeImage(String image, String safeImages) {
    assertThat(ContainerImageUser.classify(DockerImageReference.parse(image).orElseThrow(), ContainerImageUser.parseSafeImages(safeImages)))
      .isEqualTo(ContainerImageUser.DefaultUser.ROOT);
  }

  @ParameterizedTest
  @CsvSource({
    "root, true",
    "0, true",
    "0:0, true",
    "root:, true",
    "root:${GROUP}, true",
    "ContainerAdministrator, true",
    "containeradministrator:Users, true",
    "':1000', true",
    "':root', true",
    "':${GROUP}', true",
    "1000:0, false",
    "app:root, false",
    "Root, false",
    "'', false",
    "${USER:-root}, false"
  })
  void shouldCheckOnlyTheUserNameBeforeTheFirstColon(String user, boolean expected) {
    assertThat(ContainerImageUser.isPrivilegedUser(user)).isEqualTo(expected);
  }

  @Test
  void shouldNormalizeConfiguredSafeImages() {
    assertThat(ContainerImageUser.parseSafeImages(" other, example.invalid/app ,docker.io/library/alpine:3,,"))
      .containsExactlyInAnyOrder(reference("other"), reference("example.invalid/app"), reference("alpine:3"));
  }

  private static DockerImageReference reference(String name) {
    return DockerImageReference.parse(name).orElseThrow();
  }
}
