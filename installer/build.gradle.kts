plugins {
    java
    // Releases put the installer on maven.pustka.sh, next to the loader jar it carries
    `maven-publish`
}

// The installer puts this exact loader build into place, so it takes the loader's version
evaluationDependsOn(":loader")
val loader = project(":loader")
// The join test puts the example mod's jar on a server
evaluationDependsOn(":example-mod")
val exampleModJar = project(":example-mod").tasks.named<Jar>("jar").flatMap { it.archiveFile }
group = "sh.pustka.quench"
version = loader.version
base.archivesName = "quench-installer"

val minecraftVersion: String = providers.gradleProperty("minecraftVersion").get()

java {
    toolchain.languageVersion = JavaLanguageVersion.of(25)
}

repositories {
    // Mixin, as Fabric's fork, from where Fabric publishes it; everything else from Maven Central
    maven("https://maven.fabricmc.net/") {
        content { includeGroup("net.fabricmc") }
    }
    mavenCentral()
}

// What the installer copies into place: the loader jar and the libraries it runs on that Minecraft
// doesn't ship, Mixin and ASM
val bundled: Configuration by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    bundled(project(":loader"))

    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.compileJava {
    // Players run the installer with whatever Java they have, and java.com still hands out Java 8
    options.release = 8
    // Java 25's javac calls release 8 obsolete; it still builds it
    options.compilerArgs.add("-Xlint:-options")
}

tasks.compileTestJava {
    options.release = 25
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}

/** The Maven repository a launcher can fetch a bundled jar from again, or "" for none. */
fun repositoryOf(group: String, version: String): String = when {
    group == "sh.pustka.quench" -> if (version.endsWith("-SNAPSHOT")) "" else "https://maven.pustka.sh/releases/"
    group == "net.fabricmc" -> "https://maven.fabricmc.net/"
    group == "org.ow2.asm" -> "https://repo.maven.apache.org/maven2/"
    // A new dependency needs a deliberate answer to where launchers get it from
    else -> throw GradleException("The installer doesn't know which repository serves $group; add it to repositoryOf")
}

// Lists the bundled jars with their Maven names and repositories, and copies them in at their Maven paths
val bundle = tasks.register<Sync>("bundle") {
    val artifacts = bundled.incoming.artifacts
    val quenchVersion = version.toString()
    val minecraft = minecraftVersion
    val output = layout.buildDirectory.dir("bundle")
    inputs.property("quenchVersion", quenchVersion)
    inputs.property("minecraft", minecraft)
    into(output)
    from(artifacts.artifactFiles) {
        eachFile {
            val artifact = artifacts.artifacts.first { it.file.name == name }
            path = "bundle/" + mavenPath(artifact)
        }
    }
    doLast {
        val lines = mutableListOf("minecraft=$minecraft", "quench=$quenchVersion")
        artifacts.artifacts.forEachIndexed { index, artifact ->
            val (group, name, artifactVersion) = coordinates(artifact)
            lines += "library.$index.name=$group:$name:$artifactVersion"
            lines += "library.$index.repository=" + repositoryOf(group, artifactVersion)
        }
        output.get().file("quench-installer.properties").asFile.writeText(lines.joinToString("\n", postfix = "\n"))
    }
}

val loaderCoordinates = Triple(loader.group.toString(), "quench", loader.version.toString())

/** group, name and version of a resolved jar; the loader comes from this build, under its published name. */
fun coordinates(artifact: org.gradle.api.artifacts.result.ResolvedArtifactResult): Triple<String, String, String> =
    when (val id = artifact.id.componentIdentifier) {
        is org.gradle.api.artifacts.component.ModuleComponentIdentifier -> Triple(id.group, id.module, id.version)
        is org.gradle.api.artifacts.component.ProjectComponentIdentifier -> loaderCoordinates
        else -> throw GradleException("Unexpected bundled artifact ${artifact.id}")
    }

fun mavenPath(artifact: org.gradle.api.artifacts.result.ResolvedArtifactResult): String {
    val (group, name, artifactVersion) = coordinates(artifact)
    return "${group.replace('.', '/')}/$name/$artifactVersion/$name-$artifactVersion.jar"
}

sourceSets.main {
    resources.srcDir(bundle)
}

tasks.jar {
    manifest.attributes(
        "Main-Class" to "sh.pustka.quench.installer.Installer",
        "Implementation-Title" to "Quench installer",
        "Implementation-Version" to project.version,
    )
    // The installer is Apache-2.0 like the loader, and carries the notices of what it bundles
    from(rootDir.resolve("LICENSE")) { into("META-INF") }
}

publishing {
    publications {
        // The jar alone: players run it, and nothing builds against it
        create<MavenPublication>("installer") {
            artifactId = "quench-installer"
            artifact(tasks.jar)
        }
    }
}

// Publishing to maven.pustka.sh; see the script for the credentials it takes
apply(from = rootDir.resolve("gradle/pustka-repository.gradle.kts"))

// Tests that start the game open its window, so they run only when asked: -Pinstaller.gameTests=true
val gameTests = providers.gradleProperty("installer.gameTests").map { it.toBoolean() }.getOrElse(false)

// The join test's stand-in for the player: a Java agent that presses Download on Quench's join screen
val joinAgent: SourceSet = sourceSets.create("joinAgent")
tasks.named<JavaCompile>("compileJoinAgentJava") {
    options.release = 25
}
val joinAgentJar = tasks.register<Jar>("joinAgentJar") {
    archiveFileName = "join-agent.jar"
    destinationDirectory = layout.buildDirectory.dir("join-agent")
    from(joinAgent.output)
    manifest.attributes("Premain-Class" to "sh.pustka.quench.installer.agent.JoinAgent")
}

tasks.test {
    useJUnitPlatform {
        if (!gameTests) {
            excludeTags("game")
        }
    }
    if (gameTests) {
        // The benchmark's probe tells when the game reaches its title screen, and ends it there
        dependsOn(":bench:probeJar")
        // The join test puts the example mod on a server and joins it through the agent
        dependsOn(":example-mod:jar", joinAgentJar)
        // Asking for the game tests means running them, whatever ran before
        outputs.upToDateWhen { false }
    }
    val testRun = layout.buildDirectory.dir("test-run")
    workingDir(testRun)
    doFirst { testRun.get().asFile.mkdirs() }
    val jar = tasks.jar.flatMap { it.archiveFile }
    inputs.file(jar).withPropertyName("installerJar")
    val java8 = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(8) }
    val java25 = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25) }
    // Where Tongs keeps Mojang's files; tests that need the real server or client skip when it has none
    val tongsCache = gradle.gradleUserHomeDir.resolve("caches/tongs")
    val probe = rootDir.resolve("bench/build/probe/probe.jar")
    jvmArgumentProviders.add(CommandLineArgumentProvider {
        listOf(
            "-Dquench.installer.jar=${jar.get().asFile.absolutePath}",
            "-Dquench.installer.java8=${java8.get().executablePath.asFile.absolutePath}",
            "-Dquench.installer.java25=${java25.get().executablePath.asFile.absolutePath}",
            "-Dquench.installer.tongsCache=${tongsCache.absolutePath}",
            "-Dquench.installer.minecraft=$minecraftVersion",
            "-Dquench.installer.probe=${probe.absolutePath}",
            "-Dquench.installer.exampleMod=${exampleModJar.get().asFile.absolutePath}",
            "-Dquench.installer.joinAgent=${joinAgentJar.get().archiveFile.get().asFile.absolutePath}",
            // The join test's server and client folders; the server's is the one place the test accepts the EULA
            "-Dquench.installer.joinTest=${rootDir.resolve("loader/build/join-test").absolutePath}",
        )
    })
}
