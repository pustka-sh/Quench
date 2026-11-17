plugins {
    id("sh.pustka.tongs")
}

// bench:fabric-mods with Sodium, Lithium and FerriteCore beside the generated mods and Fabric API:
// the generated workload on an optimized Fabric, to compare with bench:quench-mods
tongs {
    minecraftVersion = providers.gradleProperty("minecraftVersion")
    runDirectory = layout.buildDirectory.dir("run")
}

apply(from = "../fabric/fabric-launch.gradle.kts")

for (task in listOf("runClient", "clientLaunchSpec", "runServer", "serverLaunchSpec")) {
    tasks.named(task) {
        dependsOn(":bench:mods:generateOptimizedFabricMods")
    }
}
