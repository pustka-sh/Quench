plugins {
    // The loader's game-side hooks compile against Minecraft like any mod
    id("sh.pustka.tongs")
    // Mods outside this repo, such as the template's, get Quench from a Maven repository
    `maven-publish`
}

group = "sh.pustka.quench"
version = "0.1.0-SNAPSHOT"

base.archivesName = "quench"

java {
    // So a mod's IDE shows Quench's API with its sources and comments
    withSourcesJar()
}

publishing {
    publications {
        create<MavenPublication>("quench") {
            artifactId = "quench"
            from(components["java"])
        }
    }
}

// Publishing to maven.pustka.sh; see the script for the credentials it takes
apply(from = rootDir.resolve("gradle/pustka-repository.gradle.kts"))

tongs {
    minecraftVersion = providers.gradleProperty("minecraftVersion")
}

repositories {
    mavenCentral()
}

// Tiny stand-ins for the vanilla classes Quench patches, so tests run without Mojang's jar
val fakeGame: SourceSet = sourceSets.create("fakeGame") {
    // Mojang's DataFixerUpper, which the fake data fixers build with as vanilla's do; tests get it
    // from Minecraft's libraries on their own classpath
    compileClasspath += sourceSets.main.get().compileClasspath.filter {
        it.name.startsWith("datafixerupper") || it.name.startsWith("fastutil") || it.name.startsWith("guava")
    }
}
val fakeGameJar = tasks.register<Jar>("fakeGameJar") {
    archiveFileName = "fake-game.jar"
    destinationDirectory = layout.buildDirectory.dir("fake-game")
    from(fakeGame.output)
}

// A tiny mod built against Quench's API, for testing discovery and entrypoints
val fakeMod: SourceSet = sourceSets.create("fakeMod") {
    // Quench's API and Mixin's annotations, as a real mod would compile against
    compileClasspath += sourceSets.main.get().output + sourceSets.main.get().compileClasspath
}
val fakeModJar = tasks.register<Jar>("fakeModJar") {
    archiveFileName = "fake-mod.jar"
    destinationDirectory = layout.buildDirectory.dir("fake-game")
    from(fakeMod.output)
}

dependencies {
    // Mixin, as Fabric's fork, with the ASM it runs on; the versions Fabric Loader 0.20.1 uses on 26.3.
    // api, because mods compile against Mixin's annotations and sometimes ASM types.
    api("net.fabricmc:sponge-mixin:0.17.5+mixin.0.8.7") { isTransitive = false }
    for (module in listOf("asm", "asm-analysis", "asm-commons", "asm-tree", "asm-util")) {
        api("org.ow2.asm:$module:9.10.1")
    }

    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// Apache-2.0 asks every copy to carry the license, and the jars are the copies people get
for (name in listOf("jar", "sourcesJar")) {
    tasks.named<Jar>(name) {
        from(rootDir.resolve("LICENSE")) { into("META-INF") }
    }
}

tasks.jar {
    manifest.attributes(
        // Read at launch and shown in the window title and on the title screen
        "Implementation-Title" to "Quench",
        "Implementation-Version" to project.version,
        // Hot reload: Tongs' dev runs start Quench's jar as a Java agent, which hands it class redefinition
        "Premain-Class" to "sh.pustka.quench.launch.DevAgent",
        "Agent-Class" to "sh.pustka.quench.launch.DevAgent",
        "Can-Redefine-Classes" to "true",
    )
}

tasks.test {
    useJUnitPlatform()
    // Mixin keeps global state for the whole JVM, so each test class gets a fresh one
    forkEvery = 1
    // The fake game has no real registries for Anneal's placeholder block; ChunkPlaceholdersTest
    // covers Anneal against Minecraft's real NBT classes instead
    systemProperty("quench.anneal", "false")
    // No test asks the real Modrinth: joining's tests point this at a stand-in of their own
    systemProperty("quench.modrinth.api", "http://127.0.0.1:9/v2")
    // Minecraft's log4j config, which tests pick up from the classpath, writes logs/ into the working directory
    val testRun = layout.buildDirectory.dir("test-run")
    workingDir(testRun)
    doFirst { testRun.get().asFile.mkdirs() }
    val jar = fakeGameJar.flatMap { it.archiveFile }
    val modJar = fakeModJar.flatMap { it.archiveFile }
    // Quench's own jar as a Java agent, as in a dev run with hot reload, so its tests can redefine classes
    val agentJar = tasks.jar.flatMap { it.archiveFile }
    inputs.file(jar).withPropertyName("fakeGameJar")
    inputs.file(modJar).withPropertyName("fakeModJar")
    inputs.file(agentJar).withPropertyName("agentJar")
    jvmArgumentProviders.add(CommandLineArgumentProvider {
        listOf("-Dquench.test.fakeGame=${jar.get().asFile.absolutePath}", "-Dquench.test.fakeMod=${modJar.get().asFile.absolutePath}",
            "-javaagent:${agentJar.get().asFile.absolutePath}")
    })
}
