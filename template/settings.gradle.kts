pluginManagement {
    repositories {
        // Tongs, Quench's Gradle plugin. Until it's on a public repository, publish it from Quench's
        // repo with ./gradlew :loader:publishToMavenLocal :tongs:publishToMavenLocal; see README.md
        mavenLocal()
        gradlePluginPortal()
    }
}

plugins {
    // Downloads a JDK 25 to build with, and a JetBrains Runtime for hot reload, when there's none installed
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "examplemod"
