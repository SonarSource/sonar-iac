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
import org.jspecify.annotations.Nullable;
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
    "gcr.io/distroless/static-debian12:latest, ROOT",
    "gcr.io/distroless/static-debian12, ROOT",
    "gcr.io/distroless/static-debian12@sha256:aaaa, UNKNOWN",
    "gcr.io/distroless/static-debian12:latest@sha256:aaaa, ROOT",
    "gcr.io/distroless/static-debian12:nonroot@sha256:aaaa, NON_ROOT",
    "gcr.io/other/static-debian12:latest, UNKNOWN",
    "bitnami/postgresql:17, NON_ROOT",
    "cgr.dev/chainguard/nginx:latest, NON_ROOT",
    "cgr.dev/chainguard/wolfi-base:latest, UNKNOWN",
    "cgr.dev/other/nginx:latest, UNKNOWN",
    "example.invalid/app:1, UNKNOWN",
    "public.ecr.aws/lambda/python:3.12, PLATFORM_ASSIGNED",
    "amazon/aws-lambda-nodejs:22, PLATFORM_ASSIGNED",
    "docker.io/amazon/aws-lambda-nodejs:22, PLATFORM_ASSIGNED",
    "public.ecr.aws/other/python:3.12, UNKNOWN",
    "amazon/other:1, UNKNOWN",
    "example.invalid/amazon/aws-lambda-nodejs:22, UNKNOWN",
    "docker.io/library/alpine:3, ROOT",
    "index.docker.io/alpine, ROOT",
    "library/alpine, ROOT",
    "docker.io/bitnami/postgresql:17, NON_ROOT",
    "docker.io/nginxinc/nginx-unprivileged, NON_ROOT",
    "docker.io/library/scratch, SCRATCH",
    "example.invalid/library/alpine, UNKNOWN",
    "example.invalid/postgres:17, UNKNOWN",
    "mongo:8.0-windowsservercore-ltsc2022, MICROSOFT_ADMINISTRATOR",
    "mongo:8.0-nanoserver, NON_ROOT",
    "redis:3-windowsservercore, MICROSOFT_ADMINISTRATOR",
    "redis:3-nanoserver, MICROSOFT_ADMINISTRATOR",
    "docker.io:5000/bitnami/app, UNKNOWN",
    "docker.io:5000/alpine, UNKNOWN",
    "gcr.io:443/distroless/static-debian12:nonroot, NON_ROOT"
  })
  void shouldPreserveDefaultUserClassification(String name, ContainerImageUser.DefaultUser expected) {
    assertThat(ContainerImageUser.classify(DockerImageReference.parse(name).orElseThrow(), Set.of(), true, null)).isEqualTo(expected);
  }

  @ParameterizedTest
  @CsvSource(nullValues = "null", value = {
    "postgres:17, true, null, NON_ROOT",
    "postgres, true, postgres, NON_ROOT",
    "postgres, true, -c, NON_ROOT",
    "postgres, true, sh, ROOT",
    "postgres, false, null, ROOT",
    "docker.io/library/postgres:17, true, null, NON_ROOT",
    "mariadb, true, mysqld, NON_ROOT",
    "rabbitmq, true, rabbitmq-server, NON_ROOT",
    "rabbitmq, true, -x, NON_ROOT",
    "rabbitmq, true, rabbitmqctl, NON_ROOT",
    "mongo, true, mongos, NON_ROOT",
    "mongo, true, /usr/bin/mongod, ROOT",
    "redis, true, /usr/local/etc/redis/redis.conf, NON_ROOT",
    "redis, true, redis-cli, ROOT",
    "mysql, true, mysqld_safe, ROOT",
    "example.invalid/postgres:17, true, null, UNKNOWN",
    "mongo:8.0-windowsservercore, true, mongod, MICROSOFT_ADMINISTRATOR",
    "bitnami/postgresql:17, false, sh, NON_ROOT",
    "alpine, false, null, ROOT"
  })
  void shouldDropRootOnlyWhenTheImageEntrypointRunsAServerCommand(String image, boolean runsImageEntrypoint, @Nullable String firstCommandArgument,
    ContainerImageUser.DefaultUser expected) {
    assertThat(ContainerImageUser.classify(DockerImageReference.parse(image).orElseThrow(), Set.of(), runsImageEntrypoint, firstCommandArgument))
      .isEqualTo(expected);
  }

  @ParameterizedTest
  @CsvSource({
    "alpine:3, alpine",
    "docker.io/library/alpine, alpine",
    "alpine:3, docker.io/library/alpine:3",
    "alpine:3@sha256:aaaa, alpine:3",
    "alpine@sha256:aaaa, alpine@sha256:aaaa",
    "alpine, alpine:latest",
    "mcr.microsoft.com/windows/servercore:ltsc2022, mcr.microsoft.com/windows/servercore",
    "postgres:17, postgres",
    "public.ecr.aws/lambda/python:3.12, public.ecr.aws/lambda/python"
  })
  void shouldLetConfiguredSafeImagesWinOverBuiltInRules(String image, String safeImages) {
    assertThat(ContainerImageUser.classify(DockerImageReference.parse(image).orElseThrow(), ContainerImageUser.parseSafeImages(safeImages), false, null))
      .isEqualTo(ContainerImageUser.DefaultUser.NON_ROOT);
  }

  @Test
  void shouldKeepScratchRootDespiteConfiguredSafeImages() {
    assertThat(ContainerImageUser.classify(DockerImageReference.parse("scratch").orElseThrow(), ContainerImageUser.parseSafeImages("scratch"), true, null))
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
    assertThat(ContainerImageUser.classify(DockerImageReference.parse(image).orElseThrow(), ContainerImageUser.parseSafeImages(safeImages), false, null))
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
