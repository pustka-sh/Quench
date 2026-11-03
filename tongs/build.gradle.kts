plugins {
    `java-gradle-plugin`
}

group = "sh.pustka.tongs"
version = "0.1.0-SNAPSHOT"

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

tasks.withType<JavaCompile>().configureEach {
    // The plugin runs inside the Gradle daemon, and Gradle 9 supports daemons on Java 17+
    options.release = 17
    options.encoding = "UTF-8"
}

tasks.jar {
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
