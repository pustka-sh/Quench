plugins {
    id("sh.pustka.tongs")
}

// bench:fabric as a player who optimizes it would set it up: Fabric API with Sodium, Lithium and
// FerriteCore, pinned in bench:mods. No other mods, so it compares with bench:quench and bench:fabric
tongs {
    minecraftVersion = providers.gradleProperty("minecraftVersion")
    runDirectory = layout.buildDirectory.dir("run")
}

apply(from = "../fabric/fabric-launch.gradle.kts")

for (task in listOf("runClient", "clientLaunchSpec")) {
    tasks.named(task) {
        dependsOn(":bench:mods:optimizedFabricMods")
    }
}
// The server's mods folder is run/server/mods
for (task in listOf("runServer", "serverLaunchSpec")) {
    tasks.named(task) {
        dependsOn(":bench:mods:optimizedFabricServerMods")
    }
}
