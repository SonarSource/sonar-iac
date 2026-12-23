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
plugins {
    id("org.sonarsource.cloud-native.code-style-conventions")
    id("org.sonarsource.cloud-native.java-conventions")
}

description = "SonarSource IaC Analyzer :: Extensions :: Kubernetes"

val common by sourceSets.creating

configurations {
    // Make `main` source set have same dependencies as `common`.
    getByName("implementation").extendsFrom(getByName("commonImplementation"))
    getByName("runtimeOnly").extendsFrom(getByName("commonRuntimeOnly"))
}

val commonConfiguration = configurations.create("common")
val commonJar by tasks.registering(Jar::class) {
    group = "build"
    archiveClassifier.set("common")
    from(common.output)
}
artifacts.add(commonConfiguration.name, commonJar)

tasks.named<Jar>("jar") {
    from(common.output)
    // Because same packages exist in both source sets, package-info.java files will be duplicated
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

dependencies {
    "commonCompileOnly"(libs.jspecify)
    "commonImplementation"(projects.iacCommon)

    // Alternatively, `implementation(common.output)` could be used. However, it cannot be analyzed by the releasability check.
    implementation(project(":iac-extensions:kubernetes", configuration = "common"))
    implementation(libs.sonar.lint.plugin.api) {
        // sonar-plugin-api is provided by the platform at runtime
        exclude(group = "org.sonarsource.api.plugin", module = "sonar-plugin-api")
    }
    implementation(project(":sonar-helm-for-iac", "goBinaries"))
    implementation(project(":sonar-helm-for-iac"))
    implementation(libs.google.protobuf)

    testRuntimeOnly(project(":sonar-helm-for-iac", "goBinaries"))
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.junit.pioneer)
    testImplementation(libs.assertj.core)
    testImplementation(libs.mockito.core)
    testImplementation(libs.sonar.plugin.api.scanner.impl)
    testImplementation(libs.sonar.sensor.test.fixtures)
    testImplementation(libs.sonar.plugin.api.test.fixtures)
    testImplementation(libs.sonar.analyzer.test.commons)
    testImplementation(testFixtures(project(":iac-common")))
    testImplementation(libs.sonar.lint.analysis.engine)
    testImplementation(platform(libs.jackson.bom))
    testImplementation(libs.awaitility)
}

tasks.named<JacocoReport>("jacocoTestReport") {
    sourceSets(common)
}

tasks.processResources {
    // The version names the archives of sonar-helm-for-iac in the static resources of the plugin ZIP
    val projectVersion = project.version.toString()
    inputs.property("version", projectVersion)
    filesMatching("org/sonar/iac/helm/sonar-helm-for-iac.properties") {
        expand("version" to projectVersion)
    }
}
