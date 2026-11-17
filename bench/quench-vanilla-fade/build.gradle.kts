plugins {
    id("sh.pustka.tongs")
}

// bench:quench with vanilla's 2 s loading-screen fade instead of Quench's 0.3 s
// (-Dquench.loadingScreen=vanilla turns off only that patch). Fabric keeps vanilla's fade, so this
// shows how much of Quench's lead to the title screen is the shorter fade alone
tongs {
    minecraftVersion = providers.gradleProperty("minecraftVersion")
    runDirectory = layout.buildDirectory.dir("run")
}

dependencies {
    quench(project(":loader"))
}

tasks.withType<JavaExec>().matching { it.name == "runClient" || it.name == "clientLaunchSpec" }.configureEach {
    jvmArgs("-Dquench.loadingScreen=vanilla")
}
