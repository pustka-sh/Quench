plugins {
    // The loader's game-side hooks compile against Minecraft like any mod
    id("sh.pustka.tongs")
}

group = "sh.pustka.quench"
version = "0.1.0-SNAPSHOT"

base.archivesName = "quench"

tongs {
    minecraftVersion = providers.gradleProperty("minecraftVersion")
}

repositories {
    mavenCentral()
}

// Tiny stand-ins for the vanilla classes Quench patches, so tests run without Mojang's jar
val fakeGame: SourceSet = sourceSets.create("fakeGame")
val fakeGameJar = tasks.register<Jar>("fakeGameJar") {
    archiveFileName = "fake-game.jar"
    destinationDirectory = layout.buildDirectory.dir("fake-game")
    from(fakeGame.output)
}

// A tiny mod built against Quench's API, for testing discovery and entrypoints
val fakeMod: SourceSet = sourceSets.create("fakeMod") {
    compileClasspath += sourceSets.main.get().output
}
val fakeModJar = tasks.register<Jar>("fakeModJar") {
    archiveFileName = "fake-mod.jar"
    destinationDirectory = layout.buildDirectory.dir("fake-game")
    from(fakeMod.output)
}

dependencies {
    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.jar {
    // Read at launch and shown in the window title and on the title screen
    manifest.attributes(
        "Implementation-Title" to "Quench",
        "Implementation-Version" to project.version,
    )
}

tasks.test {
    useJUnitPlatform()
    // Minecraft's log4j config, which tests pick up from the classpath, writes logs/ into the working directory
    val testRun = layout.buildDirectory.dir("test-run")
    workingDir(testRun)
    doFirst { testRun.get().asFile.mkdirs() }
    val jar = fakeGameJar.flatMap { it.archiveFile }
    val modJar = fakeModJar.flatMap { it.archiveFile }
    inputs.file(jar).withPropertyName("fakeGameJar")
    inputs.file(modJar).withPropertyName("fakeModJar")
    jvmArgumentProviders.add(CommandLineArgumentProvider {
        listOf("-Dquench.test.fakeGame=${jar.get().asFile.absolutePath}", "-Dquench.test.fakeMod=${modJar.get().asFile.absolutePath}")
    })
}
