plugins {
    id("sh.pustka.tongs")
}

// The same game as bench:vanilla, started through Fabric Loader with no mods, the way Fabric's
// installer sets it up for the official launcher: vanilla's arguments plus the libraries and
// main classes from https://meta.fabricmc.net/v2/versions/loader/26.3/0.20.1/profile/json
// (and .../server/json). Versions are pinned so results stay comparable over time.
tongs {
    minecraftVersion = providers.gradleProperty("minecraftVersion")
    runDirectory = layout.buildDirectory.dir("run")
}

repositories {
    maven("https://maven.fabricmc.net/") {
        name = "Fabric"
        content {
            includeGroup("net.fabricmc")
            includeGroup("org.ow2.asm")
        }
    }
}

val fabricLoader = configurations.dependencyScope("fabricLoader")

dependencies {
    for (library in listOf(
        "net.fabricmc:fabric-loader:0.20.1",
        "net.fabricmc:sponge-mixin:0.17.5+mixin.0.8.7",
        "org.ow2.asm:asm:9.10.1",
        "org.ow2.asm:asm-analysis:9.10.1",
        "org.ow2.asm:asm-commons:9.10.1",
        "org.ow2.asm:asm-tree:9.10.1",
        "org.ow2.asm:asm-util:9.10.1",
    )) {
        // The profile lists every library, as the launcher would see them
        "fabricLoader"(library) { isTransitive = false }
    }
}

for (classpath in listOf("runtimeClasspath", "serverRuntimeClasspath")) {
    configurations.named(classpath) { extendsFrom(fabricLoader.get()) }
}

tasks.withType<JavaExec>().matching { it.name == "runClient" || it.name == "clientLaunchSpec" }.configureEach {
    mainClass = "net.fabricmc.loader.impl.launch.knot.KnotClient"
    jvmArgs("-DFabricMcEmu= net.minecraft.client.main.Main ")
}

tasks.withType<JavaExec>().matching { it.name == "runServer" || it.name == "serverLaunchSpec" }.configureEach {
    mainClass = "net.fabricmc.loader.impl.launch.knot.KnotServer"
}
