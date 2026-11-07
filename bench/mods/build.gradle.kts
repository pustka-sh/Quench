plugins {
    // The template mod compiles against Minecraft, Quench's API and Mixin's annotations like any mod
    id("sh.pustka.tongs")
}

tongs {
    minecraftVersion = providers.gradleProperty("minecraftVersion")
}

repositories {
    mavenCentral()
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
