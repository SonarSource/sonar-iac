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

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

public final class ContainerImageUser {

  private static final String REGISTRY_DOCKER_HUB = "docker.io";
  private static final String REGISTRY_MICROSOFT = "mcr.microsoft.com";
  private static final String REGISTRY_GOOGLE = "gcr.io";
  private static final String REGISTRY_CHAINGUARD = "cgr.dev";
  private static final String REGISTRY_DOCKER_HARDENED_IMAGES = "dhi.io";
  private static final String REGISTRY_AWS_PUBLIC_ECR = "public.ecr.aws";
  private static final String DISTROLESS = "distroless";
  private static final String MONGO = "mongo";

  private static final Set<String> ROOT_IMAGES = Set.of("aerospike", "almalinux", "alpine", "alt", "amazoncorretto",
    "amazonlinux", "arangodb", "archlinux", "backdrop", "bash", "buildpack-deps", "busybox", "caddy", "cirros", "clearlinux", "clefos",
    "clojure", "composer", "consul", "couchdb", "crate", "dart", "debian", "drupal", "eclipse-temurin", "elixir", "erlang", "express-gateway",
    "fedora", "friendica", "gazebo", "gcc", "golang", "haskell", "haxe", "hitch", "httpd", "hylang", "ibmjava", "influxdb", "joomla", "jruby",
    "julia", "kapacitor", "mageia", "matomo", "maven", "mediawiki", "monica", "mono", "nats", "nats-streaming", "neurodebian", "nextcloud",
    "nginx", "notary", "openjdk", "oraclelinux", "orientdb", "perl", "photon", "php", "phpmyadmin", "php-zendserver", "plone", "postfixadmin",
    "pypy", "python", "redmine", "registry", "rethinkdb", "rockylinux", "ros", "ruby", "rust", "r-base", "sapmachine", "satosa", "silverpeas",
    "sl", "spiped", "swipl", "telegraf", "tomcat", "tomee", "traefik", "ubuntu", "xwiki", "yourls", "bonita", "cassandra", "centos", "chronograf",
    "convertigo", "couchbase", "docker", "eclipse-mosquitto", "eggdrop", "ghost", "gradle", "mongo-express", "node",
    "rakudo-star", "sonarqube", "storm", "swift", "teamspeak", "zookeeper");
  private static final Set<String> NON_ROOT_IMAGES = Set.of("adminer", "api-firewall", "elasticsearch", "emqx", "flink", "fluentd", "geonetwork", "groovy",
    "haproxy", "ibm-semeru-runtimes", "irssi", "jetty", "jobber", "kibana", "kong", "lightstreamer", "logstash", "memcached", "neo4j", "odoo", "open-liberty",
    "percona", "rocket.chat", "solr", "varnish", "vault", "websphere-liberty", "znc", "nginxinc/nginx-unprivileged");
  // Official server images whose entrypoint script switches from root to the server user (gosu) for a server command or a leading option,
  // which it prefixes with the server command:
  // https://github.com/docker-library/postgres/blob/b488f03fdff3/17/bookworm/docker-entrypoint.sh#L333-L335.
  // rabbitmq doesn't prefix options, but then fails to start:
  // https://github.com/docker-library/rabbitmq/blob/207fd52b2694/4.3/ubuntu/docker-entrypoint.sh#L50
  private static final Map<String, Predicate<String>> SERVER_COMMANDS = Map.of(
    // https://github.com/docker-library/mariadb/blob/0d99c3d3d774/11.8/docker-entrypoint.sh#L688-L699
    "mariadb", Set.of("mariadbd", "mysqld")::contains,
    // Any mongo* command: https://github.com/docker-library/mongo/blob/81c08853947d/8.0/docker-entrypoint.sh#L12-L22
    MONGO, command -> command.startsWith(MONGO),
    // https://github.com/docker-library/mysql/blob/4fc9c40422de/8.4/docker-entrypoint.sh#L369-L380
    "mysql", "mysqld"::equals,
    // https://github.com/docker-library/postgres/blob/b488f03fdff3/17/bookworm/docker-entrypoint.sh#L337-L343
    "postgres", "postgres"::equals,
    // Any rabbitmq* command: https://github.com/docker-library/rabbitmq/blob/207fd52b2694/4.3/ubuntu/docker-entrypoint.sh#L5-L10
    "rabbitmq", command -> command.startsWith("rabbitmq"),
    // A .conf file gets the server command prefixed, like an option:
    // https://github.com/docker-library/redis/blob/30e7d6b51c8e/7.4/alpine/docker-entrypoint.sh#L6-L13
    "redis", command -> "redis-server".equals(command) || command.endsWith(".conf"));
  // "go" and the apk-equipped OS base images default to root: https://images.chainguard.dev/directory/image/go/specifications.
  private static final Set<String> CHAINGUARD_ROOT_IMAGES = Set.of("go", "wolfi-base", "chainguard-base", "chainguard-base-fips");
  private static final Set<String> DOTNET_ROOTLESS_REPOSITORIES = Set.of("dotnet/aspnet", "dotnet/runtime", "dotnet/runtime-deps");

  // Rules match the familiar image form; the first rule matching the registry, the namespace (null: any) and the predicate decides.
  // Images no rule matches are UNKNOWN. The SERVER_COMMANDS images are classified before these rules.
  private static final List<ImageRule> RULES = List.of(
    // mcr.microsoft.com: only the chiseled and distroless .NET images run as non-root
    // (https://github.com/dotnet/dotnet-docker/blob/main/documentation/distroless.md); the others may run as root or ContainerAdministrator.
    new ImageRule(REGISTRY_MICROSOFT, "dotnet", image -> DOTNET_ROOTLESS_REPOSITORIES.contains(image.repository())
      && tagMatches(image, tag -> tag.contains("chiseled") || tag.contains(DISTROLESS)), DefaultUser.NON_ROOT),
    new ImageRule(REGISTRY_MICROSOFT, null, image -> true, DefaultUser.MICROSOFT_ADMINISTRATOR),
    // Distroless images (https://github.com/googlecontainertools/distroless) run as non-root only when nonroot-tagged: the nonroot and
    // debug-nonroot images set user 65532, the others user 0 (Config.User of gcr.io/distroless/static-debian12 and base-debian12).
    new ImageRule(REGISTRY_GOOGLE, DISTROLESS, image -> tagMatches(image, tag -> tag.startsWith("nonroot") || tag.startsWith("debug-nonroot")),
      DefaultUser.NON_ROOT),
    // A digest alone may name a nonroot image, so only a tag or a bare name is known to run as root.
    new ImageRule(REGISTRY_GOOGLE, DISTROLESS, image -> image.tag() != null || image.digest() == null, DefaultUser.ROOT),
    // cgr.dev is multi-tenant (every customer org gets a private namespace too), so only the public "chainguard" namespace is trusted.
    new ImageRule(REGISTRY_CHAINGUARD, "chainguard", image -> !CHAINGUARD_ROOT_IMAGES.contains(image.imageName()), DefaultUser.NON_ROOT),
    // Docker Hardened Images run as non-root by default: https://docs.docker.com/dhi/
    new ImageRule(REGISTRY_DOCKER_HARDENED_IMAGES, null, image -> true, DefaultUser.NON_ROOT),
    // AWS Lambda runs function images as a least-privileged user it assigns:
    // https://docs.aws.amazon.com/lambda/latest/dg/images-create.html#images-reqs
    new ImageRule(REGISTRY_AWS_PUBLIC_ECR, "lambda", image -> true, DefaultUser.PLATFORM_ASSIGNED),
    new ImageRule(REGISTRY_DOCKER_HUB, "amazon", image -> image.imageName().startsWith("aws-lambda-"), DefaultUser.PLATFORM_ASSIGNED),
    // Docker Hub: Bitnami images run as non-root (https://docs.bitnami.com/kubernetes/faq/configuration/use-non-root/).
    new ImageRule(REGISTRY_DOCKER_HUB, "bitnami", image -> true, DefaultUser.NON_ROOT),
    // The two name lists are disjoint, so their order does not matter.
    new ImageRule(REGISTRY_DOCKER_HUB, null, image -> ROOT_IMAGES.contains(image.repository()), DefaultUser.ROOT),
    new ImageRule(REGISTRY_DOCKER_HUB, null, image -> NON_ROOT_IMAGES.contains(image.repository()), DefaultUser.NON_ROOT));

  // PLATFORM_ASSIGNED: root in the image, but the platform the image is built for runs it as a non-root user it assigns.
  public enum DefaultUser {
    NON_ROOT, ROOT, PLATFORM_ASSIGNED, MICROSOFT_ADMINISTRATOR, SCRATCH, UNKNOWN
  }

  private record ImageRule(String registry, @Nullable String namespace, Predicate<DockerImageReference> matches, DefaultUser user) {
    boolean appliesTo(DockerImageReference image) {
      return isOnRegistry(image) && (namespace == null || namespace.equals(image.namespace())) && matches.test(image);
    }

    // familiar() leaves only Docker Hub images without a registry, so docker.io with a port is another registry.
    // Other registries ignore the port: gcr.io:443 is gcr.io.
    private boolean isOnRegistry(DockerImageReference image) {
      return REGISTRY_DOCKER_HUB.equals(registry) ? (image.registry() == null) : registry.equals(image.registryHost());
    }
  }

  private ContainerImageUser() {
  }

  /**
   * Classifies the default user of an image by its {@link DockerImageReference#familiar() familiar} form.
   * Configured safe images win over every rule except scratch.
   * The {@code SERVER_COMMANDS} images count as non-root only when the workload runs their entrypoint with no command, an option or a server
   * command.
   */
  public static DefaultUser classify(DockerImageReference image, Set<DockerImageReference> safeImages, boolean runsImageEntrypoint,
    @Nullable String firstCommandArgument) {
    var normalized = image.familiar();
    if (normalized.isScratch()) {
      return DefaultUser.SCRATCH;
    }
    if (safeImages.stream().anyMatch(safeImage -> isSafeImage(normalized, safeImage))) {
      return DefaultUser.NON_ROOT;
    }
    var serverCommands = normalized.registryHost() == null ? SERVER_COMMANDS.get(normalized.repository()) : null;
    if (serverCommands != null) {
      return serverImageUser(normalized, serverCommands, runsImageEntrypoint, firstCommandArgument);
    }
    return RULES.stream()
      .filter(rule -> rule.appliesTo(normalized))
      .findFirst()
      .map(ImageRule::user)
      .orElse(DefaultUser.UNKNOWN);
  }

  /**
   * Whether a {@code user[:group]} value names root or the Windows administrator; only the name before the first colon counts.
   * A group without a name ({@code :1000}) runs as root: Docker replaces the user of the image and leaves the user id at 0.
   * Pass the value as written: {@code ${UID}:${GID}} resolved without its variables would leave {@code :} and count as root.
   */
  public static boolean isPrivilegedUser(String user) {
    String name = user.split(":", 2)[0];
    return "root".equals(name) || "0".equals(name) || "containerAdministrator".equalsIgnoreCase(name) || user.startsWith(":");
  }

  // Windows variants have no entrypoint script and keep the user of their Windows base:
  // https://kubernetes.io/docs/concepts/security/windows-security/#container-users
  private static DefaultUser serverImageUser(DockerImageReference image, Predicate<String> isServerCommand, boolean runsImageEntrypoint,
    @Nullable String firstCommandArgument) {
    if (tagMatches(image, tag -> tag.contains("nanoserver"))) {
      // Nano Server runs as ContainerUser, and mongo's images end on USER ContainerUser:
      // https://github.com/docker-library/mongo/blob/81c08853947d/8.0/windows/nanoserver-ltsc2022/Dockerfile#L14
      // The 2017 redis images set no user and are not verified.
      return MONGO.equals(image.repository()) ? DefaultUser.NON_ROOT : DefaultUser.MICROSOFT_ADMINISTRATOR;
    }
    if (tagMatches(image, tag -> tag.contains("windowsservercore"))) {
      // Server Core runs as ContainerAdministrator.
      return DefaultUser.MICROSOFT_ADMINISTRATOR;
    }
    // No command keeps the image's own CMD, which starts the server.
    var runsServer = firstCommandArgument == null || firstCommandArgument.startsWith("-") || isServerCommand.test(firstCommandArgument);
    return runsImageEntrypoint && runsServer ? DefaultUser.NON_ROOT : DefaultUser.ROOT;
  }

  /**
   * Parses the comma-separated {@code safeImages} rule property into familiar image references.
   * An entry with a tag or digest matches only that tag or digest.
   */
  public static Set<DockerImageReference> parseSafeImages(String safeImages) {
    return Stream.of(safeImages.split(","))
      .flatMap(name -> DockerImageReference.parse(name.trim()).stream())
      .map(DockerImageReference::familiar)
      .collect(Collectors.toSet());
  }

  private static boolean isSafeImage(DockerImageReference image, DockerImageReference safeImage) {
    return safeImage.withoutTagOrDigest().equals(image.withoutTagOrDigest())
      && (safeImage.tag() == null || safeImage.tag().equals(image.effectiveTag()))
      && (safeImage.digest() == null || safeImage.digest().equals(image.digest()));
  }

  private static boolean tagMatches(DockerImageReference image, Predicate<String> predicate) {
    String tag = image.tag();
    return tag != null && predicate.test(tag);
  }
}
