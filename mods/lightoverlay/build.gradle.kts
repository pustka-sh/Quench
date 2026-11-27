plugins {
    id("sh.pustka.tongs")
}

tongs {
    minecraftVersion = providers.gradleProperty("minecraftVersion")
}

dependencies {
    quench(project(":loader"))
}
