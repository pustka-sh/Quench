# Quench

Quench is a mod loader for Minecraft: Java Edition, built as an alternative to Fabric, Quilt, Forge and NeoForge. It targets the 26.x line (Java 25) and aims for fast startup, low memory and CPU use, and mods that keep working across Minecraft updates.

Starting with 26.x, Mojang ships Java Edition unobfuscated, so Quench and its tooling compile against Mojang's jar directly, with no remapping step.

The full design is in [Minecraft Loader Spec.md](Minecraft%20Loader%20Spec.md).

> **Status: early development.** The client starts through Quench and shows Quench's branding, but mods can't be loaded yet.

## What's here

| Directory | What it is |
| --- | --- |
| [`loader/`](loader) | The Quench loader (`sh.pustka.quench`): launch entry, game class loader and class patching |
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

On Windows, use `gradlew.bat`. The first run downloads the client, its libraries and its assets into `~/.gradle/caches/tongs`. Assets the official launcher already has are reused after their hashes are checked.

The game runs from `example-mod/run/` as an offline player named `Dev`. Singleplayer works; online-mode servers need a real account, which dev runs don't sign in with.

## Using Tongs in a mod

```kotlin
plugins {
    id("sh.pustka.tongs")
}

tongs {
    minecraftVersion = "26.1.2"
    // runDirectory = layout.projectDirectory.dir("run")
    // username = "Dev"
}

dependencies {
    // Launch through the Quench loader instead of vanilla's main class
    quench(project(":loader"))
}
```

Tongs applies `java-library`, picks the Java toolchain from Mojang's version file, and puts the client jar and its libraries on the compile and runtime classpaths. They never end up in a published mod's dependency metadata.

| Task | What it does |
| --- | --- |
| `runClient` | Starts the client with the same arguments the official launcher would use |
| `downloadAssets` | Downloads textures, sounds and language files (`runClient` depends on it) |

## How Quench boots the game

1. `sh.pustka.quench.launch.QuenchClient` replaces `net.minecraft.client.main.Main` as the main class.
2. It loads Minecraft through its own class loader, so each game class can be changed as it loads.
3. Changes are made with the JDK's built-in Class-File API, not Mixin or ASM. Each one is logged, and one whose target code has moved logs a warning instead of crashing the game.
4. It then calls Minecraft's own `main` method.

Today Quench makes three changes: it reports the client brand as `quench`, adds its version to the window title, and adds a line to the title screen.

## Legal

Quench never redistributes Minecraft. Tongs downloads the game from Mojang on your machine. Quench is not affiliated with Mojang or Microsoft.

The license hasn't been chosen yet (MIT or LGPL, see the spec).
