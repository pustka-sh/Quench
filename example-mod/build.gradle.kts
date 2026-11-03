plugins {
    id("sh.pustka.tongs")
}

tongs {
    minecraftVersion = "26.1.2"
}

dependencies {
    // Once Quench is published this becomes quench("sh.pustka.quench:quench:<version>")
    quench(project(":loader"))
}
