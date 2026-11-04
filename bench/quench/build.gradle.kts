plugins {
    id("sh.pustka.tongs")
}

// The same game as bench:vanilla, started through the Quench loader with no mods
tongs {
    minecraftVersion = providers.gradleProperty("minecraftVersion")
    runDirectory = layout.buildDirectory.dir("run")
}

dependencies {
    quench(project(":loader"))
}
