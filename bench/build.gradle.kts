plugins {
    java
}

java {
    // The probe rewrites game classes with the Class-File API, final since Java 24
    toolchain.languageVersion = JavaLanguageVersion.of(25)
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("com.google.code.gson:gson:2.13.2")

    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}

// The Java agent every benchmarked game runs with; only the probe package goes in it
val probeJar = tasks.register<Jar>("probeJar") {
    archiveFileName = "probe.jar"
    destinationDirectory = layout.buildDirectory.dir("probe")
    from(sourceSets.main.map { it.output }) {
        include("sh/pustka/quench/bench/probe/**")
    }
    manifest.attributes("Premain-Class" to "sh.pustka.quench.bench.probe.Probe")
}

val profiles = providers.gradleProperty("bench.profiles").getOrElse("vanilla,quench,fabric").split(",").map { it.trim() }
// In-game runs: -Pbench.world=30 plays 30 s in a singleplayer world after loading. Only clients play
val worldSeconds = providers.gradleProperty("bench.world").getOrElse("0").toInt()
val sides = if (worldSeconds > 0) listOf("client")
            else providers.gradleProperty("bench.sides").getOrElse("client,server").split(",").map { it.trim() }

tasks.register<JavaExec>("benchmark") {
    group = "verification"
    description = "Times Minecraft starting up vanilla, through Quench and through Fabric. Options: -Pbench.runs=10, " +
            "-Pbench.profiles=vanilla,quench,fabric, -Pbench.sides=client,server, -Pbench.acceptEula=true (needed for the server), " +
            "-Pbench.world=30 (play 30 s in a singleplayer world instead of stopping at the title screen), " +
            "-Pbench.variants=\"g1=-XX:-UseZGC -XX:+UseG1GC;...\" (run each profile again with these JVM flags)."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "sh.pustka.quench.bench.Harness"
    dependsOn(probeJar)
    for (profile in profiles) {
        for (side in sides) {
            dependsOn(":bench:$profile:${side}LaunchSpec")
        }
    }

    val specs = profiles.flatMap { profile ->
        sides.map { side -> "$profile-$side=" + rootDir.resolve("bench/$profile/build/tongs/launch/$side.json").absolutePath }
    }
    val probe = probeJar.flatMap { it.archiveFile }
    val out = layout.buildDirectory.dir(if (worldSeconds > 0) "reports/bench-world" else "reports/bench")
    // The world in-game runs start from is made once from the vanilla server's, which has the benchmark seed
    val worldTemplate = rootDir.resolve("bench/vanilla/build/run/server/world")
    val worldCache = layout.buildDirectory.dir("bench-world")
    val runs = providers.gradleProperty("bench.runs").orElse("10")
    val acceptEula = providers.gradleProperty("bench.acceptEula").map { it.toBoolean() }.orElse(false)
    val minecraft = providers.gradleProperty("minecraftVersion")
    val histograms = providers.gradleProperty("bench.histograms").map { it.toBoolean() }.orElse(false)
    // Extra JVM flags for every run, separated by spaces, e.g. -Pbench.jvmArgs=-Dlog4j2.configurationFile=debug.xml
    val extraJvmArgs = providers.gradleProperty("bench.jvmArgs").map { it.trim().split(Regex("\\s+")).filter(String::isNotEmpty) }.orElse(emptyList())
    // JVM flags to measure: each variant runs every profile again with its flags added, taking turns with it,
    // e.g. -Pbench.variants="g1=-XX:-UseZGC -XX:+UseG1GC;nopretouch=-XX:-AlwaysPreTouch" adds quench+g1 and quench+nopretouch
    val variants = providers.gradleProperty("bench.variants").map { value ->
        value.split(";").map(String::trim).filter(String::isNotEmpty)
    }.orElse(emptyList())
    val onlineServices = providers.gradleProperty("bench.onlineServices").map { it.toBoolean() }.orElse(false)
    val cold = providers.gradleProperty("bench.cold").map { it.toBoolean() }.orElse(false)
    // Profiles run in a new random order each round; -Pbench.seed=N repeats an order, -Pbench.order=fixed turns it off
    val order = providers.gradleProperty("bench.order").orElse("shuffled")
    val seed = providers.gradleProperty("bench.seed")
    // The commit the loader and harness were built from, recorded with the results
    val revision = providers.exec {
        commandLine("git", "describe", "--tags", "--always", "--dirty", "--abbrev=40")
        isIgnoreExitValue = true
    }.standardOutput.asText.map { it.trim().ifEmpty { "unknown" } }
    argumentProviders.add(CommandLineArgumentProvider {
        buildList {
            specs.forEach { add("--spec"); add(it) }
            add("--probe"); add(probe.get().asFile.absolutePath)
            add("--out"); add(out.get().asFile.absolutePath)
            add("--runs"); add(runs.get())
            add("--minecraft"); add(minecraft.get())
            if (acceptEula.get()) add("--accept-eula")
            if (histograms.get()) add("--histograms")
            extraJvmArgs.get().forEach { add("--jvm-arg"); add(it) }
            variants.get().forEach { add("--variant"); add(it) }
            if (onlineServices.get()) add("--online-services")
            if (cold.get()) add("--cold")
            add("--order"); add(order.get())
            if (seed.isPresent) { add("--seed"); add(seed.get()) }
            add("--revision"); add(revision.get())
            if (worldSeconds > 0) {
                add("--world"); add(worldSeconds.toString())
                add("--world-template"); add(worldTemplate.absolutePath)
                add("--world-cache"); add(worldCache.get().asFile.absolutePath)
            }
        }
    })
}
