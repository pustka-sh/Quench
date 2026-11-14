plugins {
    id("sh.pustka.tongs")
}

// The same game as bench:vanilla, started through Fabric Loader with no mods; see fabric-launch.gradle.kts
tongs {
    minecraftVersion = providers.gradleProperty("minecraftVersion")
    runDirectory = layout.buildDirectory.dir("run")
}

apply(from = "fabric-launch.gradle.kts")
