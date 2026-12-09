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
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

public final class ContainerImageUser {

  private static final String DOCKER_HUB = "docker.io";
  private static final String MICROSOFT_REGISTRY = "mcr.microsoft.com";

  private static final Set<String> ROOT_IMAGES = Set.of("aerospike", "almalinux", "alpine", "alt", "amazoncorretto",
    "amazonlinux", "arangodb", "archlinux", "backdrop", "bash", "buildpack-deps", "busybox", "caddy", "cirros", "clearlinux", "clefos",
    "clojure", "composer", "consul", "couchdb", "crate", "dart", "debian", "drupal", "eclipse-temurin", "elixir", "erlang", "express-gateway",
    "fedora", "friendica", "gazebo", "gcc", "golang", "haskell", "haxe", "hitch", "httpd", "hylang", "ibmjava", "influxdb", "joomla", "jruby",
    "julia", "kapacitor", "mageia", "matomo", "maven", "mediawiki", "monica", "mono", "nats", "nats-streaming", "neurodebian", "nextcloud",
    "nginx", "notary", "openjdk", "oraclelinux", "orientdb", "perl", "photon", "php", "phpmyadmin", "php-zendserver", "plone", "postfixadmin",
    "pypy", "python", "redmine", "registry", "rethinkdb", "rockylinux", "ros", "ruby", "rust", "r-base", "sapmachine", "satosa", "silverpeas",
    "sl", "spiped", "swipl", "telegraf", "tomcat", "tomee", "traefik", "ubuntu", "xwiki", "yourls", "bonita", "cassandra", "centos", "chronograf",
    "convertigo", "couchbase", "docker", "eclipse-mosquitto", "eggdrop", "ghost", "gradle", "mariadb", "mongo", "mongo-express", "mysql", "node",
    "postgres", "rabbitmq", "rakudo-star", "redis", "sonarqube", "storm", "swift", "teamspeak", "zookeeper");
  private static final Set<String> NON_ROOT_IMAGES = Set.of("adminer", "api-firewall", "elasticsearch", "emqx", "flink", "fluentd", "geonetwork", "groovy",
    "haproxy", "ibm-semeru-runtimes", "irssi", "jetty", "jobber", "kibana", "kong", "lightstreamer", "logstash", "memcached", "neo4j", "odoo", "open-liberty",
    "percona", "rocket.chat", "solr", "varnish", "vault", "websphere-liberty", "znc", "nginxinc/nginx-unprivileged");
  // "go" and the apk-equipped OS base images default to root: https://images.chainguard.dev/directory/image/go/specifications.
  private static final Set<String> CHAINGUARD_ROOT_IMAGES = Set.of("go", "wolfi-base", "chainguard-base", "chainguard-base-fips");
  private static final Set<String> DOTNET_ROOTLESS_REPOSITORIES = Set.of("dotnet/aspnet", "dotnet/runtime", "dotnet/runtime-deps");

  // The first rule matching the registry, the namespace (null: any) and the predicate decides.
  private static final List<ImageRule> RULES = List.of(
    // Chiseled (Ubuntu) and distroless (Azure Linux) .NET images run as non-root by default:
    // https://github.com/dotnet/dotnet-docker/blob/main/documentation/distroless.md
    new ImageRule(MICROSOFT_REGISTRY, "dotnet", image -> DOTNET_ROOTLESS_REPOSITORIES.contains(image.repository())
      && tagMatches(image, tag -> tag.contains("chiseled") || tag.contains("distroless")), DefaultUser.NON_ROOT),
    new ImageRule(MICROSOFT_REGISTRY, null, image -> true, DefaultUser.MICROSOFT_ADMINISTRATOR),
    // Distroless images (https://github.com/googlecontainertools/distroless) run as non-root only when nonroot-tagged.
    new ImageRule("gcr.io", "distroless", image -> tagMatches(image, tag -> tag.startsWith("nonroot") || tag.startsWith("debug-nonroot")),
      DefaultUser.NON_ROOT),
    // cgr.dev is multi-tenant (every customer org gets a private namespace too), so only the public "chainguard" namespace is trusted.
    new ImageRule("cgr.dev", "chainguard", image -> !CHAINGUARD_ROOT_IMAGES.contains(image.imageName()), DefaultUser.NON_ROOT),
    new ImageRule("dhi.io", null, image -> true, DefaultUser.NON_ROOT),
    new ImageRule(DOCKER_HUB, "bitnami", image -> true, DefaultUser.NON_ROOT),
    new ImageRule(DOCKER_HUB, null, image -> ROOT_IMAGES.contains(image.repository()), DefaultUser.ROOT),
    new ImageRule(DOCKER_HUB, null, image -> NON_ROOT_IMAGES.contains(image.repository()), DefaultUser.NON_ROOT));

  public enum DefaultUser {
    NON_ROOT, ROOT, MICROSOFT_ADMINISTRATOR, SCRATCH, UNKNOWN
  }

  private record ImageRule(String registry, @Nullable String namespace, Predicate<DockerImageReference> matches, DefaultUser user) {
    boolean appliesTo(DockerImageReference image) {
      return isOnRegistry(image) && (namespace == null || namespace.equals(image.namespace())) && matches.test(image);
    }

    // familiar() leaves only Docker Hub images without a registry, so docker.io with a port is another registry.
    // Other registries ignore the port: gcr.io:443 is gcr.io.
    private boolean isOnRegistry(DockerImageReference image) {
      return DOCKER_HUB.equals(registry) ? (image.registry() == null) : registry.equals(image.registryHost());
    }
  }

  private ContainerImageUser() {
  }

  /**
   * Classifies the default user of an image by its {@link DockerImageReference#familiar() familiar} form, so {@code docker.io/library/alpine}
   * counts as {@code alpine}. Configured safe images, parsed by {@link #parseSafeImages(String)}, win over every built-in rule except scratch.
   */
  public static DefaultUser classify(DockerImageReference image, Set<DockerImageReference> safeImages) {
    var normalized = image.familiar();
    if (normalized.isScratch()) {
      return DefaultUser.SCRATCH;
    }
    if (safeImages.stream().anyMatch(safeImage -> isSafeImage(normalized, safeImage))) {
      return DefaultUser.NON_ROOT;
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
