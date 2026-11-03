plugins {
    // The loader's game-side hooks compile against Minecraft like any mod
    id("sh.pustka.tongs")
}

group = "sh.pustka.quench"
version = "0.1.0-SNAPSHOT"

base.archivesName = "quench"

tongs {
    minecraftVersion = "26.1.2"
}

tasks.jar {
    // Read at launch and shown in the window title and on the title screen
    manifest.attributes(
        "Implementation-Title" to "Quench",
        "Implementation-Version" to project.version,
    )
}
