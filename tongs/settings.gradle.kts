plugins {
    // Part of Tongs runs on Java 25; downloads a JDK only when none is installed locally
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "tongs"
