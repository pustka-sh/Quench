pluginManagement {
    // Tongs is built from source here, so example-mod always runs against the current plugin
    includeBuild("tongs")
}

plugins {
    // Downloads a matching JDK only when none is installed locally
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "quench"

include("loader")
include("example-mod")
// The startup benchmark: the harness itself, and one launch profile per loader it compares
include("bench", "bench:vanilla", "bench:quench", "bench:fabric")
// A set of generated mods for timing startup with many mods, and the profiles that load them
include("bench:mods", "bench:quench-mods", "bench:fabric-mods")
