import java.security.MessageDigest

plugins {
    // The template mod compiles against Minecraft, Quench's API and Mixin's annotations like any mod
    id("sh.pustka.tongs")
}

tongs {
    minecraftVersion = providers.gradleProperty("minecraftVersion")
}

repositories {
    mavenCentral()
    maven("https://maven.fabricmc.net/") {
        name = "Fabric"
        content {
            includeGroup("net.fabricmc.fabric-api")
        }
    }
    // Modrinth's Maven endpoint, for the optimization mods the optimized Fabric profiles add
    exclusiveContent {
        forRepository {
            maven("https://api.modrinth.com/maven") { name = "Modrinth" }
        }
        filter { includeGroup("maven.modrinth") }
    }
}

dependencies {
    quench(project(":loader"))
}

// The generator renames the template's classes with ASM, the version Quench's Mixin runs on
val generator: SourceSet = sourceSets.create("generator")
dependencies {
    "generatorImplementation"("org.ow2.asm:asm-commons:9.10.1")
}

// How many mods, and what each one adds; see ModGenerator
val count = providers.gradleProperty("bench.mods").orElse("200")
val blocks = providers.gradleProperty("bench.mods.blocks").orElse("10")
val items = providers.gradleProperty("bench.mods.items").orElse("5")
val features = providers.gradleProperty("bench.mods.classes").orElse("40")

tasks.register<JavaExec>("generateMods") {
    group = "verification"
    description = "Writes the generated mods into bench:quench-mods' mods folder. Options: -Pbench.mods=200, " +
            "-Pbench.mods.blocks=10, -Pbench.mods.items=5, -Pbench.mods.classes=40 (per mod)."
    classpath = generator.runtimeClasspath
    mainClass = "sh.pustka.quench.bench.mods.ModGenerator"
    val template = sourceSets.main.get().output
    val out = rootDir.resolve("bench/quench-mods/build/run/mods")
    inputs.files(template).withPropertyName("template")
    inputs.property("count", count)
    inputs.property("blocks", blocks)
    inputs.property("items", items)
    inputs.property("features", features)
    outputs.dir(out)
    argumentProviders.add(CommandLineArgumentProvider {
        listOf(template.classesDirs.singleFile.absolutePath, out.absolutePath, count.get(), blocks.get(), items.get(), features.get())
    })
}

// Fabric API, which Fabric mods need for their assets and data to load, and which every Fabric pack
// has. The one jar a player installs, with its modules inside, pinned like bench:fabric's loader.
val fabricApi = configurations.dependencyScope("fabricApi")
val fabricApiJar = configurations.resolvable("fabricApiJar") {
    extendsFrom(fabricApi.get())
}
dependencies {
    "fabricApi"("net.fabricmc.fabric-api:fabric-api:0.166.2+26.3") { isTransitive = false }
}

// The optimizations a Fabric player most often installs, for the optimized Fabric profiles: Sodium
// (rendering), Lithium (game logic) and FerriteCore (memory). ModernFix, often on such lists, has no
// 26.3 build. Pinned with the SHA-512 Modrinth lists for each file, checked before every use.
val fabricOptimizationPins = mapOf(
    "maven.modrinth:sodium:mc26.3-0.9.3-beta.5-fabric" to
        "343e63958e3867077ecbfa752dbc0ce079e1244d7a125309258ade62bc13aecb95c47378d4f42e76369c957c1f97c29dd751551151b65136830374d553cd275c",
    "maven.modrinth:lithium:mc26.3-0.26.3-fabric" to
        "2ca92fb530135d2baddf0ba4cc4f93976234876a38c4aa02b487b2552400f005afcfbeebf5373fb4396fe2020537a42d7597b8da5a52b904355ef51d5fef07ad",
    "maven.modrinth:ferrite-core:9.0.0-fabric" to
        "d81fa97e11784c19d42f89c2f433831d007603dd7193cee45fa177e4a6a9c52b384b198586e04a0f7f63cd996fed713322578bde9a8db57e1188854ae5cbe584",
)
val fabricOptimizations = configurations.dependencyScope("fabricOptimizations")
val fabricOptimizationJars = configurations.resolvable("fabricOptimizationJars") {
    extendsFrom(fabricOptimizations.get())
}
dependencies {
    for (module in fabricOptimizationPins.keys) {
        "fabricOptimizations"(module) { isTransitive = false }
    }
}
// Modrinth's Maven names each file <project>-<version>.jar
val pinnedHashes: Map<String, String> = fabricOptimizationPins.mapKeys { (module, _) ->
    val (_, name, version) = module.split(":")
    "$name-$version.jar"
}

/**
 * Writes Fabric mods into [mods], a profile's mods folder under bench/: [count] generated mods built for Fabric Loader,
 * beside the jars in [extras]. Fails if a pinned optimization mod doesn't match its hash.
 */
fun registerFabricMods(name: String, description: String, mods: String, count: Provider<String>, extras: FileCollection) =
    tasks.register<JavaExec>(name) {
        group = "verification"
        this.description = description
        classpath = generator.runtimeClasspath
        mainClass = "sh.pustka.quench.bench.mods.ModGenerator"
        val template = sourceSets.main.get().output
        val out = rootDir.resolve("bench/$mods")
        val hashes = pinnedHashes
        inputs.files(template).withPropertyName("template")
        inputs.files(extras).withPropertyName("extras")
        inputs.property("count", count)
        inputs.property("blocks", blocks)
        inputs.property("items", items)
        inputs.property("features", features)
        outputs.dir(out)
        doFirst {
            for (file in extras.files) {
                val expected = hashes[file.name] ?: continue
                val actual = MessageDigest.getInstance("SHA-512").digest(file.readBytes())
                    .joinToString("") { byte -> "%02x".format(byte) }
                check(actual == expected) { "${file.name} has SHA-512 $actual, but $expected is pinned" }
            }
        }
        argumentProviders.add(CommandLineArgumentProvider {
            listOf(template.classesDirs.singleFile.absolutePath, out.absolutePath, count.get(), blocks.get(), items.get(), features.get(),
                "fabric") + extras.files.map { it.absolutePath }
        })
    }

registerFabricMods("generateFabricMods",
    "Writes the same generated mods, built for Fabric Loader, with Fabric API into bench:fabric-mods' mods folder. " +
            "Same options as generateMods.",
    "fabric-mods/build/run/mods", count, fabricApiJar.get())

registerFabricMods("optimizedFabricMods",
    "Puts Fabric API, Sodium, Lithium and FerriteCore into bench:fabric-optimized's mods folder.",
    "fabric-optimized/build/run/mods", providers.provider { "0" }, files(fabricApiJar, fabricOptimizationJars))

// The dedicated server runs from run/server, with a mods folder of its own. Sodium is client-only, and Fabric skips it there
registerFabricMods("optimizedFabricServerMods",
    "Puts Fabric API, Sodium, Lithium and FerriteCore into bench:fabric-optimized's server mods folder.",
    "fabric-optimized/build/run/server/mods", providers.provider { "0" }, files(fabricApiJar, fabricOptimizationJars))

registerFabricMods("generateOptimizedFabricMods",
    "Writes the generated Fabric mods beside Fabric API, Sodium, Lithium and FerriteCore into bench:fabric-optimized-mods' mods folder. " +
            "Same options as generateMods.",
    "fabric-optimized-mods/build/run/mods", count, files(fabricApiJar, fabricOptimizationJars))
