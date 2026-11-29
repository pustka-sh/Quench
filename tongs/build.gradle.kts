import java.util.Properties

plugins {
    `java-gradle-plugin`
    // Builds outside this repo, such as the template's, get Tongs from a Maven repository
    `maven-publish`
}

group = "sh.pustka.tongs"
version = "0.1.0-SNAPSHOT"

repositories {
    mavenCentral()
}

// Code that runs in a worker process on the mod's own Java (25 for Minecraft 26.x) rather than in
// the Gradle daemon, so it can use the Class-File API, Vineflower and Quench's own classes. The
// plugin only ever reaches it by name, from inside that worker.
val worker: SourceSet = sourceSets.create("worker") {
    compileClasspath += sourceSets.main.get().output
}

// The decompiler genSources runs. Mods resolve the version this file names as they build, so Tongs never bundles it
val toolVersions = Properties().apply {
    file("src/main/resources/sh/pustka/tongs/versions.properties").inputStream().use { load(it) }
}
val vineflowerVersion: String = toolVersions.getProperty("vineflower")

dependencies {
    implementation("com.google.code.gson:gson:2.13.2")
    "workerImplementation"("com.google.code.gson:gson:2.13.2")
    "workerCompileOnly"("org.vineflower:vineflower:$vineflowerVersion")

    testImplementation("org.vineflower:vineflower:$vineflowerVersion")
    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

sourceSets.test {
    compileClasspath += worker.output
    runtimeClasspath += worker.output
}

val java25 = javaToolchains.compilerFor { languageVersion = JavaLanguageVersion.of(25) }

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}

tasks.compileJava {
    // The plugin runs inside the Gradle daemon, and Gradle 9 supports daemons on Java 17+
    options.release = 17
}

for (name in listOf("compileWorkerJava", "compileTestJava")) {
    tasks.named<JavaCompile>(name) {
        javaCompiler = java25
        options.release = 25
    }
}

tasks.test {
    useJUnitPlatform()
    // The worker code's tests need the Java it runs on
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25) }
}

tasks.jar {
    from(worker.output)
    // Apache-2.0 asks every copy to carry the license; Tongs shares it with the loader, at the repository's root
    from(rootDir.resolve("../LICENSE")) { into("META-INF") }
    // Passed to the game as the launcher version
    manifest.attributes("Implementation-Version" to project.version)
}

gradlePlugin {
    plugins {
        create("tongs") {
            id = "sh.pustka.tongs"
            implementationClass = "sh.pustka.tongs.TongsPlugin"
            displayName = "Tongs"
            description = "Sets up Minecraft for Quench mod development and runs the game."
        }
    }
}

// Publishing to maven.pustka.sh, shared with the loader; see the script for the credentials it takes
apply(from = rootDir.resolve("../gradle/pustka-repository.gradle.kts"))
