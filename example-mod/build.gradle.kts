plugins {
    id("sh.pustka.tongs")
}

tongs {
    minecraftVersion = providers.gradleProperty("minecraftVersion")
}

dependencies {
    // Once Quench is published this becomes quench("sh.pustka.quench:quench:<version>")
    quench(project(":loader"))
}
