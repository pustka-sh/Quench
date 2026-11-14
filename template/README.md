# Example Mod

A starting point for a [Quench](https://github.com/pustka-sh/Quench) mod for Minecraft 26.3. It builds with Tongs, Quench's Gradle plugin, which downloads Minecraft from Mojang, runs it through Quench, checks the mod as it builds, and swaps changes into the running game.

The mod has a main entrypoint, a client entrypoint and one Mixin, which logs a line each time the title screen opens.

## Requirements

- A JDK 17 or newer to run Gradle. Minecraft needs Java 25; Gradle uses an installed JDK 25, or downloads one.
- Internet access on the first build, to download Minecraft, and Quench and Tongs from [Pustka's Maven repository](https://maven.pustka.sh).

To try changes to Quench or Tongs that aren't published yet, run `./gradlew :loader:publishToMavenLocal :tongs:publishToMavenLocal` in a checkout of Quench. Then add `mavenLocal()` above the Pustka repositories in `settings.gradle.kts` and `build.gradle.kts`.

## Building and running

```bash
./gradlew build
```

The mod's jar goes to `build/libs/`. Players put it in their game's `mods` folder.

```bash
./gradlew runClient
```

```bash
./gradlew runServer
```

On Windows, use `gradlew.bat`. The client runs from `run/` as an offline player named `Dev`, with this project loaded as a mod. The server runs from `run/server/`; on its first run it writes `eula.txt` and stops until you set `eula=true` in it, which accepts the [Minecraft EULA](https://aka.ms/MinecraftEULA).

## In an IDE

- **IntelliJ IDEA:** open this folder as a Gradle project. The import decompiles Minecraft once, so its sources show up with the right line numbers when you debug into it. It also writes three run configurations:
  - **"examplemod Client"** and **"examplemod Server":** they run or debug the game through Quench.
  - **"examplemod Hot Reload":** described under Hot reload, below.
- **VS Code:** open this folder with the Java extensions installed, then run `./gradlew genSources genVsCodeRuns`. Then the Run and Debug view has "examplemod Client" and "examplemod Server", and the task list has "examplemod: hot reload".

## Hot reload

Start the game from `runClient`, `runServer` or a run configuration, then:

```bash
./gradlew reload --continuous
```

Each time you save, Gradle rebuilds the mod and swaps the change into the running game. Try it:
1. Change what `ExampleMod.greeting()` returns while the client sits on the title screen.
2. Resize the window: the title screen opens again, and the log shows the new line.

Changed Mixins, assets and data reload too. Dev runs use a JetBrains Runtime when one is installed, such as IntelliJ's, so new fields, methods and lambdas swap in as well; otherwise Gradle downloads one once. Changes to `quench.mod.json` or the Mixin config need a restart.

## Making it yours

- **The mod's id:** it's `examplemod`, in `quench.mod.json`. Change it there and in the Mixin config's file name, which `quench.mod.json` lists, and in `rootProject.name` in `settings.gradle.kts`.
- **The package:** move `com.example.examplemod` to your own, and update `entrypoints` in `quench.mod.json` and `package` in the Mixin config.
- **The version:** `version` in `build.gradle.kts`, which the build writes into `quench.mod.json`.

Entrypoints don't have to be listed: Tongs adds every class that implements `ModInitializer`, `ClientModInitializer` or `DedicatedServerModInitializer`, as it does for `ExampleClient` here. The build also checks `quench.mod.json` and the Mixin config, and fails with a list of every problem it finds, such as an `@Inject` aimed at a method the target doesn't have.

## Continuous integration

`.github/workflows/build.yml` builds the mod on every push and pull request, and keeps the jar as an artifact. It gets Quench and Tongs from Pustka's Maven repository, as a build on your machine does, so it needs no secrets.

Minecraft is downloaded from Mojang on each machine that builds; it's never part of this repository or the mod's jar.
