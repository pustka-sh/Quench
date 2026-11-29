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
// Puts Quench into the official launcher, a dedicated server or a Prism Launcher instance
include("installer")
include("example-mod")
// Real mods on Quench's API: one written for it, and two ported from Fabric
include("mods:rubies", "mods:appleskin", "mods:lightoverlay")
// The startup benchmark: the harness itself, and one launch profile per loader it compares
include("bench", "bench:vanilla", "bench:quench", "bench:fabric")
// A set of generated mods for timing startup with many mods, and the profiles that load them
include("bench:mods", "bench:quench-mods", "bench:fabric-mods")
// Fabric as an optimizing player sets it up, and Quench with vanilla's loading-screen fade, for fair comparisons
include("bench:fabric-optimized", "bench:fabric-optimized-mods", "bench:quench-vanilla-fade")
