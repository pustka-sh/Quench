pluginManagement {
    repositories {
        // Tongs, Quench's Gradle plugin, from Pustka's Maven repository. To try unpublished changes to
        // Quench or Tongs, publish them to Maven Local and add mavenLocal() first; see README.md
        maven("https://maven.pustka.sh/releases")
        maven("https://maven.pustka.sh/snapshots")
        gradlePluginPortal()
    }
}

plugins {
    // Downloads a JDK 25 to build with, and a JetBrains Runtime for hot reload, when there's none installed
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "examplemod"
