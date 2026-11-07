plugins {
    id("sh.pustka.tongs")
}

// The same game as bench:quench, with the mods bench:mods generates in its mods folder
tongs {
    minecraftVersion = providers.gradleProperty("minecraftVersion")
    runDirectory = layout.buildDirectory.dir("run")
}

dependencies {
    quench(project(":loader"))
}

for (task in listOf("runClient", "clientLaunchSpec", "runServer", "serverLaunchSpec")) {
    tasks.named(task) {
        dependsOn(":bench:mods:generateMods")
    }
}
