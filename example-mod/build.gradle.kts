plugins {
    id("sh.pustka.tongs")
    // So a server's config/quench/sources.json can point players at it on maven.pustka.sh
    `maven-publish`
}

group = "sh.pustka.quench"
// As its quench.mod.json says
version = "1.0.0"

tongs {
    minecraftVersion = providers.gradleProperty("minecraftVersion")
}

dependencies {
    // Once Quench is published this becomes quench("sh.pustka.quench:quench:<version>")
    quench(project(":loader"))
}

// Apache-2.0 asks every copy to carry the license, and the jar is the copy servers' players get
tasks.jar {
    from(rootDir.resolve("LICENSE")) { into("META-INF") }
}

publishing {
    publications {
        // The jar alone, as a mod file: players' games load it from a server's profile, never as a dependency
        create<MavenPublication>("exampleMod") {
            artifactId = "example-mod"
            artifact(tasks.jar)
        }
    }
}

// Publishing to maven.pustka.sh's releases; see the script for the credentials it takes
apply(from = rootDir.resolve("gradle/pustka-repository.gradle.kts"))
