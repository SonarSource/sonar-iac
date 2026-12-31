/*
 * SonarSource Cloud Native Gradle Modules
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
    `kotlin-dsl`
    `java-gradle-plugin`
    jacoco
    alias(libs.plugins.spotless)
}

dependencies {
    implementation(libs.develocity)
    implementation(libs.diffplug.spotless)
    implementation(libs.diffplug.blowdryer.setup)
    implementation(platform(libs.jackson.bom)) {
        because("Override the transitive dependency from jfrog plugin")
    }
    implementation(libs.jfrog.buildinfo.gradle) {
        exclude("ch.qos.logback", "logback-core")
        exclude("org.apache.ivy", "ivy")
    }
    implementation(libs.apache.ivy)
    implementation(libs.shadow)
    implementation(libs.license.report)

    constraints {
        implementation(libs.commons.codec) {
            because("Fix CVE-2026-124077 and CVE-2026-119078 in transitive commons-codec")
        }
    }

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
}

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports.xml.required.set(true)
}

configurations.all {
    resolutionStrategy {
        // Pinned to avoid dependency risks
        force(libs.log4j.core)
        force(libs.plexus.utils)
    }
}

configurations.matching { it.name == "kotlinBouncyCastleConfiguration" }.configureEach {
    // Workaround for https://github.com/gradle/gradle/issues/35309.
    // When any of cloud-native Gradle plugins is applied in a project
    // whose Gradle version embeds Kotlin <2.3.20, there will be an unnecessary dependency on build classpath.
    withDependencies { clear() }
}

gradlePlugin {
    plugins {
        create("org.sonarsource.cloud-native.common-settings") {
            id = "org.sonarsource.cloud-native.common-settings"
            implementationClass = "org.sonarsource.cloudnative.gradle.CommonSettingsPlugin"
        }
    }
}

spotless {
    kotlin {
        ktlint().setEditorConfigPath("$rootDir/.editorconfig")
        target("src/**/*.kt")
        licenseHeaderFile(rootProject.file("LICENSE_HEADER"))
    }

    val kotlinGradleDelimiter = "(package|import|plugins|pluginManagement|dependencyResolutionManagement|repositories) "
    kotlinGradle {
        ktlint().setEditorConfigPath("$rootDir/.editorconfig")
        target("*.gradle.kts", "src/**/*.gradle.kts")
        licenseHeaderFile(rootProject.file("LICENSE_HEADER"), kotlinGradleDelimiter)
    }
}
