plugins {
    // Tongs downloads Minecraft, runs it through Quench, checks the mod as it builds, and hot reloads it
    id("sh.pustka.tongs") version "0.1.0-SNAPSHOT"
}

group = "com.example"
version = "1.0.0"

repositories {
    // Quench itself, from the same repository as Tongs; see settings.gradle.kts
    maven("https://maven.pustka.sh/releases")
    maven("https://maven.pustka.sh/snapshots")
}

tongs {
    minecraftVersion = "26.3"
}

dependencies {
    quench("sh.pustka.quench:quench:0.1.0-SNAPSHOT")
}

tasks.processResources {
    // quench.mod.json takes its version from this file
    val version = project.version.toString()
    inputs.property("version", version)
    filesMatching("quench.mod.json") {
        expand("version" to version)
    }
}
