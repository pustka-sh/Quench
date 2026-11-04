plugins {
    id("sh.pustka.tongs")
}

// Vanilla Minecraft, launched the way Tongs launches it without Quench
tongs {
    minecraftVersion = providers.gradleProperty("minecraftVersion")
    runDirectory = layout.buildDirectory.dir("run")
}
