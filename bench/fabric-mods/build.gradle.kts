plugins {
    id("sh.pustka.tongs")
}

// bench:fabric with the mods bench:mods generates in its mods folder, built for Fabric Loader, and the
// Fabric API they need: the same mods bench:quench-mods loads, so the two loaders compare like for like
tongs {
    minecraftVersion = providers.gradleProperty("minecraftVersion")
    runDirectory = layout.buildDirectory.dir("run")
}

apply(from = "../fabric/fabric-launch.gradle.kts")

for (task in listOf("runClient", "clientLaunchSpec", "runServer", "serverLaunchSpec")) {
    tasks.named(task) {
        dependsOn(":bench:mods:generateFabricMods")
    }
}
