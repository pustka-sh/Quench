# Quench

Quench is a mod loader for Minecraft: Java Edition, built as an alternative to Fabric, Quilt, Forge and NeoForge. It targets the 26.x line (Java 25), currently 26.3, and aims for fast startup, low memory and CPU use, and mods that keep working across Minecraft updates.

Starting with 26.x, Mojang ships Java Edition unobfuscated, so Quench and its tooling compile against Mojang's jar directly, with no remapping step.

The full design is in [Minecraft Loader Spec.md](Minecraft%20Loader%20Spec.md).

> **Status: early development.** The client and the dedicated server both start through Quench, and the client shows Quench's branding. Mods can't be loaded yet.

## What's here

| Directory | What it is |
| --- | --- |
| [`loader/`](loader) | The Quench loader (`sh.pustka.quench`): launch entries, game class loader and class patching |
| [`tongs/`](tongs) | Tongs (`sh.pustka.tongs`), the Gradle plugin for Quench mods: sets up Minecraft and runs the game |
| [`example-mod/`](example-mod) | A test project that uses Tongs and runs the game through Quench |

## Requirements

- A JDK 17 or newer to run Gradle.
- Java 25 for Minecraft itself. Gradle uses an installed JDK 25 if it finds one and downloads one otherwise.
- Internet access on the first build, to download Minecraft from Mojang.

## Running the game

```bash
./gradlew :example-mod:runClient
```

```bash
./gradlew :example-mod:runServer
```

On Windows, use `gradlew.bat`. The first run downloads the game, its libraries and its assets into `~/.gradle/caches/tongs`. Assets the official launcher already has are reused after their hashes are checked.

The client runs from `example-mod/run/` as an offline player named `Dev`. Singleplayer works; online-mode servers need a real account, which dev runs don't sign in with.

The server runs from `example-mod/run/server/`. On its first run it writes `eula.txt` and stops. Set `eula=true` in that file to accept the [Minecraft EULA](https://aka.ms/MinecraftEULA); Tongs never accepts it for you. Type `stop` in the console to shut the server down.

## Tests

```bash
./gradlew test :tongs:test
```

The loader's tests run against a small fake game jar built from [`loader/src/fakeGame`](loader/src/fakeGame), so they don't need Minecraft. Its classes have the same shape as the vanilla code Quench patches.

## Using Tongs in a mod

```kotlin
plugins {
    id("sh.pustka.tongs")
}

tongs {
    minecraftVersion = "26.3"
    // runDirectory = layout.projectDirectory.dir("run")
    // serverRunDirectory = layout.projectDirectory.dir("run/server")
    // username = "Dev"
}

dependencies {
    // Launch through the Quench loader instead of vanilla's main classes
    quench(project(":loader"))
}
```

Tongs applies `java-library`, picks the Java toolchain from Mojang's version file, and puts the client jar and its libraries on the compile and runtime classpaths. They never end up in a published mod's dependency metadata. The dedicated server, which Mojang ships as a bundle of jars, is unpacked and hash-checked only when `runServer` needs it.

| Task | What it does |
| --- | --- |
| `runClient` | Starts the client with the same arguments the official launcher would use |
| `runServer` | Starts the dedicated server from its unpacked jar, with `nogui` |
| `downloadAssets` | Downloads textures, sounds and language files (`runClient` depends on it) |

## How Quench boots the game

1. `sh.pustka.quench.launch.QuenchClient` and `QuenchServer` replace vanilla's client and server main classes.
2. They load Minecraft through Quench's own class loader, so each game class can be changed as it loads.
3. Changes are made with the JDK's built-in Class-File API, not Mixin or ASM. Each one is logged, and one whose target code has moved logs a warning instead of crashing the game.
4. They then call Minecraft's own `main` method.

Today Quench makes four changes:
- It reports the client brand as `quench`.
- It reports the server brand as `quench`.
- It adds its version to the window title.
- It adds a line to the title screen.

## Legal

Quench never redistributes Minecraft. Tongs downloads the game from Mojang on your machine. Quench is not affiliated with Mojang or Microsoft.

The license hasn't been chosen yet (MIT or LGPL, see the spec).
