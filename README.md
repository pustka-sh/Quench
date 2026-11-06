# Quench

Quench is a mod loader for Minecraft: Java Edition, built as an alternative to Fabric, Quilt, Forge and NeoForge. It targets the 26.x line (Java 25), currently 26.3, and aims for fast startup, low memory and CPU use, and mods that keep working across Minecraft updates.

Starting with 26.x, Mojang ships Java Edition unobfuscated, so Quench and its tooling compile against Mojang's jar directly, with no remapping step.

The full design is in [Minecraft Loader Spec.md](Minecraft%20Loader%20Spec.md).

> **Status: early development.** The client and the dedicated server both start through Quench. Mods load, their entrypoints run, their Mixins apply and they can register blocks, items and entities. Removing a mod keeps its blocks, items and entities as placeholders, `/quench leftovers` lists or deletes what a removed mod left behind, and worlds are backed up when their mods change. There's no mod API yet beyond entrypoints, and mods' textures and models aren't loaded yet.

## What's here

| Directory | What it is |
| --- | --- |
| [`loader/`](loader) | The Quench loader (`sh.pustka.quench`): launch entries, game class loader and class patching |
| [`tongs/`](tongs) | Tongs (`sh.pustka.tongs`), the Gradle plugin for Quench mods: sets up Minecraft and runs the game |
| [`example-mod/`](example-mod) | A test project that uses Tongs and runs the game through Quench |
| [`bench/`](bench) | The startup benchmark: a harness, a probe agent, and one launch profile per loader it compares |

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

## Benchmarks

```bash
./gradlew :bench:benchmark -Pbench.acceptEula=true
```

This times Minecraft starting up three ways, all with no mods: vanilla, through Quench, and through Fabric Loader. It measures what the spec's success metrics define:
- **Client:** from process start to the title screen, the moment the loading overlay is gone.
- **Server:** from process start to the "Done" line.

Each profile gets one warm-up run, then 10 measured runs, with the profiles taking turns. Each run also records:
- CPU time
- the live heap (what a full GC leaves, counted by a class histogram)
- non-heap memory
- classes loaded
- timestamps for each startup phase: Minecraft's `main`, the resource reload, and, on the server, `initServer`

Mojang's online services are made unreachable during runs. The dev account can't sign in, so its lookups only wait on the network, which used to add anywhere from nothing to over 3 seconds per client run. With the services cut off, they all fail at once. The report goes to `bench/build/reports/bench/report.md`, and every run's raw numbers to `results.json` next to it.

| Option | Default | What it does |
| --- | --- | --- |
| `-Pbench.runs=N` | 10 | Measured runs per profile |
| `-Pbench.profiles=vanilla,quench` | `vanilla,quench,fabric` | Which launch profiles to compare |
| `-Pbench.sides=client` | `client,server` | Which sides to benchmark |
| `-Pbench.histograms=true` | off | Also writes each run's full class histogram next to its result, for finding what takes up the heap |
| `-Pbench.cold=true` | off | Cold start: deletes every loader's caches in the game directories (`.quench`, `.fabric`) before each run. The OS file cache stays warm |
| `-Pbench.onlineServices=true` | off | Lets the game reach Mojang's online services, so network latency is included |
| `-Pbench.jvmArgs="-Dx=y ..."` | none | Extra JVM flags for every run, separated by spaces, for diagnostics |
| `-Pbench.acceptEula=true` | off | Writes `eula=true` into the benchmark servers' folders, which accepts the [Minecraft EULA](https://aka.ms/MinecraftEULA). Without it, server benchmarks stop and explain why |

Game windows open and close during client runs, so leave the machine alone while it works.

Every run is launched with exactly the command Tongs would use: `clientLaunchSpec` and `serverLaunchSpec` write it to JSON instead of running it. A small Java agent ([`bench/src/main/java/sh/pustka/quench/bench/probe`](bench/src/main/java/sh/pustka/quench/bench/probe)) records the measurements at the marker and then ends the process. It works the same way whichever loader runs the game, so comparing another loader only needs another launch profile next to [`bench/vanilla`](bench/vanilla) and [`bench/quench`](bench/quench).

The [`bench/fabric`](bench/fabric) profile starts the game the way Fabric's installer sets it up for the official launcher. It uses vanilla's arguments plus the libraries and main classes from Fabric's own launcher profile for that version. Fabric Loader 0.20.1 is pinned so results stay comparable over time.

## Using Tongs in a mod

```kotlin
plugins {
    id("sh.pustka.tongs")
}

tongs {
    minecraftVersion = "26.3" // this repo reads it from gradle.properties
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
| `clientLaunchSpec`, `serverLaunchSpec` | Write the exact command `runClient` or `runServer` would run to `build/tongs/launch/`, without starting the game |

## Writing a mod

A mod is a jar with a `quench.mod.json` at its root. [`example-mod`](example-mod) is a working one:

```json
{
  "schema": 1,
  "id": "examplemod",
  "version": "1.0.0",
  "name": "Example Mod",
  "environment": "*",
  "entrypoints": {
    "main": ["com.example.ExampleMod"],
    "client": ["com.example.ExampleClient"]
  },
  "depends": {
    "quench": "0.1.x",
    "minecraft": "26.3.x"
  }
}
```

- **`id`:** 2 to 64 lowercase letters, digits, `-` or `_`, starting with a letter.
- **`environment`:** `*`, `client` or `server`. A mod for the other side is skipped, not reported.
- **`entrypoints`:** classes implementing `sh.pustka.quench.api.ModInitializer` (`main`, both sides), `ClientModInitializer` (`client`) or `DedicatedServerModInitializer` (`server`).
  - `main` entrypoints run during Minecraft's bootstrap, once vanilla's own content is registered and before the built-in registries freeze, so they can register blocks and items.
  - The side's own entrypoints run once the bootstrap has finished, before the window opens or the server starts.
  - If one throws, the crash names the mod and the class.
- **`depends` and `breaks`:** map mod ids to versions. Besides mod ids, `minecraft`, `quench` and `java` are built in.
  - Ranges can be exact (`1.4.2`), wildcards (`26.3.x`, `1.x`, `*`), comparisons (`>=0.1.0`), `^1.2.0` (same major version) or `~1.2.0` (same minor version).
  - Constraints separated by spaces must all hold, and `||` separates alternatives.
  - Comparisons rank pre-releases below their release, so `0.1.0-SNAPSHOT` doesn't meet `>=0.1.0`, but wildcards include them.

Players put mod jars in the game directory's `mods` folder. If any mod's dependencies aren't met, Quench lists every problem at once in plain language and exits without starting the game:

```
Quench can't start because of 2 problems with your mods:
  - Example Mod needs Minecraft 26.1.x; you have 26.3
  - Example Mod needs the mod "fabric-api", which isn't installed
```

During development, `runClient` and `runServer` load the project being built as a mod; Tongs passes its classes and resources folders to Quench.

### Blocks, items and entities

Mods register content from their `main` entrypoint with vanilla's own registries. The example mod adds a block and its item:

```java
ResourceKey<Block> blockKey = ResourceKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath("examplemod", "ruby_block"));
Block rubyBlock = Registry.register(BuiltInRegistries.BLOCK, blockKey,
        new Block(BlockBehaviour.Properties.of().setId(blockKey).strength(3.0F, 6.0F)));
ResourceKey<Item> itemKey = ResourceKey.create(Registries.ITEM, blockKey.identifier());
BlockItem item = Registry.register(BuiltInRegistries.ITEM, itemKey,
        new BlockItem(rubyBlock, new Item.Properties().setId(itemKey).useBlockDescriptionPrefix()));
item.registerBlocks(Item.BY_BLOCK, item);
```

Quench doesn't load mods' assets yet, so on the client such a block draws as Minecraft's missing-model block, and its name shows as a translation key.

Entity types register the same way; the example mod adds `examplemod:ruby_marker`, an invisible entity that only holds a number. Its tracking range is 0, like vanilla's marker, so it never reaches the client. An entity that does would need a client renderer, and Quench has no way to register one yet. Vanilla would log "No data fixer registered" as an error for every mod's entity type; Quench skips that check outside the `minecraft` namespace.

### Mixins

Quench runs [Mixin](https://github.com/FabricMC/Mixin) using Fabric's fork, the same version Fabric Loader uses on 26.3. Mods list their Mixin configs in `quench.mod.json`:

```json
"mixins": ["examplemod.mixins.json"]
```

The config is a standard Mixin config. Classes under `client` or `server` apply only on that side:

```json
{
  "required": true,
  "minVersion": "0.8",
  "package": "com.example.mixin",
  "compatibilityLevel": "JAVA_25",
  "client": ["TitleScreenMixin"],
  "server": ["DedicatedServerMixin"]
}
```

- **No refmaps:** 26.x is unobfuscated, so Mixins target vanilla's real names and need no refmaps or annotation processor.
- **Mixin starts only when needed:** only if some mod lists a config. Without one, startup doesn't pay for it.
- **Patch order:** Mixins apply after Quench's own patches.
- **Caching:** the transform cache holds only Quench's own patches for now, so Mixins are applied again on every launch.

The spec's [Mod API design](Minecraft%20Loader%20Spec.md#mod-api-design) explains why mods that use Mixins count as tied to one Minecraft version.

## World safety: Anneal

Without a loader's help, removing a mod destroys what it added: the next time their chunks load, Minecraft turns its blocks into air and drops their block entities, its items vanish from chests, inventories and the ground, and its entities are skipped for good. Anneal, Quench's world safety, prevents that:
- **Block placeholders:** as a chunk loads, each block whose mod isn't installed becomes a `quench:placeholder` block. Its block entity keeps the original block state and the original block entity's data, such as a modded chest's items.
  - Placeholders can't be broken in survival, pushed by pistons or blown up, and drop nothing.
  - Quench doesn't load assets yet, so the client draws them as the missing-model block.
- **Item placeholders:** each stack of an item whose mod isn't installed becomes a stack of `quench:placeholder` items, named "Placeholder for examplemod:ruby_block". The original stack, components and all, is kept in its custom data.
  - This covers every item Minecraft reads from saved data: containers, player inventories and equipment, items on the ground or in item frames, and items inside other items, like a shulker box's contents.
  - Placeholders stack only up to the count they started with, so no stack grows past what the original item allowed. A split stack comes back as two stacks.
  - Anything Minecraft reads as NBT counts, so a command's NBT naming a missing item makes a placeholder too. Data packs' JSON doesn't: a recipe naming a missing item still fails as it does in vanilla.
- **Entity placeholders:** each entity whose mod isn't installed becomes a `quench:placeholder` entity in the same spot, with the same UUID, keeping all of the original's saved data.
  - It does nothing: it doesn't move, can't be hurt, pushed or blown up, and sets off nothing.
  - It never reaches a client, so it's invisible.
  - Anything riding the entity, such as a vanilla mob on a modded mount, stays riding the placeholder.
  - Only entities loading from saved data count: chunks, players' vehicles, passengers. Spawners and commands naming a missing entity still fail as in vanilla.
- **Restore on reinstall:** when the mod is back, placeholders turn back into the original blocks, items and entities, block entities, components, riders and all.
- **Clean removal:** `/quench leftovers` lists what removed mods left behind, and `/quench leftovers delete <mod>` deletes one mod's leftovers for good.
  - **Listing:** for each mod, how many blocks, items and entities it left, by name, with one location to click on. It saves the world first, then reads every saved chunk and player, so it also finds what's in chunks that haven't loaded since the mod went.
  - **Deleting:** blocks turn to air, along with what they kept, such as a modded chest's contents. Items leave containers, inventories and ender chests, and an item on the ground goes with its item. Entities go, and whatever rode them stays where it is.
  - **While the game runs:** loaded chunks and online players change in place, the way `/setblock` and `/data` change things. Everything else changes as saved, a little each tick, so the server doesn't stall.
  - **What counts:** only names that aren't registered. If a mod is still installed but an update dropped one of its blocks, deleting that mod's leftovers removes just that block. Vanilla's own blocks, items and entities never count.
  - **Who can:** it takes the same permission as `/fill`, so an op on a server, or cheats in singleplayer. The backup made when the mod was removed still has everything.
  - **Not covered:** a removed mod's items inside another removed mod's placeholders, and spawners or beehives set to one of its entities. Something moved while the command runs can be missed; running it again finds it.
- **Backups:** before a world opens with a different mod list than last time, Quench zips it and says what changed, such as "1 mod removed".
  - **Where:** on the client, backups go in vanilla's `backups` folder with a toast; on a dedicated server, in `backups` inside the server folder, with a log line.
  - **The list:** each world's mod list lives in `quench/mods.json` inside the world. A world opened through Quench for the first time counts as having had no mods, so it's backed up once.
  - **Pruning:** each world keeps its 5 newest Anneal backups. A backup never leaves less than 256 MB of free disk space; to fit one, the world's oldest backups are deleted first, and if that's not enough, it's skipped with a warning. Minecraft's own "Make Backup" zips are never touched.
- **Vanilla content:** Anneal works on saved data just before Minecraft reads it, and only for blocks, items and entities outside the `minecraft` namespace. Anything with nothing from a missing mod loads exactly as vanilla would load it. A changed chunk has its light and heightmaps recomputed.

`-Dquench.anneal=false` turns all of this off and patches none of it in. Placeholders already in a world are then unknown content too, and are lost the way vanilla loses it.

Not done yet: a removed mod's components or enchantments on vanilla items.

## How Quench boots the game

1. `sh.pustka.quench.launch.QuenchClient` and `QuenchServer` replace vanilla's client and server main classes.
2. They find the mods and check their dependencies, then load Minecraft and the mods through Quench's own class loader, so each game class can be changed as it loads.
3. Changes are made with the JDK's built-in Class-File API, not Mixin or ASM. Each one is logged, and one whose target code has moved logs a warning instead of crashing the game.
4. They then call Minecraft's own `main` method.

### Transform cache

Patched classes are cached between launches in `.quench/cache/transform/` inside the game directory, so a warm launch defines them straight from the cache without patching again. Classes the patches left unchanged are remembered too.
- **Cache key:** a hash of the Java version, the game and loader jars, and every patch. Jars are fingerprinted by path, size and modification time, so any change starts a fresh cache.
- **Storage:** each key has one packed file, memory-mapped so cached bytes stay in the OS page cache rather than on the heap.
- **Saving:** new entries are saved when the game exits, into a new file renamed into place in one step, so a crash loses only that session's entries.
- **Cleanup:** only the current key and the one before it are kept.

| System property | What it does |
| --- | --- |
| `-Dquench.transformCache=false` | Turns the cache off |
| `-Dquench.transformCache.fullHash=true` | Fingerprints jars by SHA-256 instead of size and modification time |
| `-Dquench.transformCache.verify=true` | Patches every class anyway and logs any cached bytes that differ |

With today's handful of patches, the cache makes no measurable difference to startup. It's there for when mods add many more.

Today Quench makes these changes:
- It registers its own content and runs `main` entrypoints just before the built-in registries freeze.
- It runs the side's entrypoints after Minecraft's bootstrap.
- It converts each chunk as it loads, for Anneal's block placeholders.
- It skips vanilla's data fixer check for mods' entity types.
- It reads saved item stacks through Anneal, for its item placeholders.
- It lets Anneal swap a saved entity's data before the entity is created, for its entity placeholders.
- It checks a world's mod list before the world loads, for Anneal's backups.
- It adds Quench's own commands, such as `/quench leftovers`.
- It reports the client brand as `quench`.
- It reports the server brand as `quench`.
- It adds its version to the window title.
- It adds a line to the title screen, with the number of mods loaded.

## Legal

Quench never redistributes Minecraft. Tongs downloads the game from Mojang on your machine. Quench is not affiliated with Mojang or Microsoft.

The license hasn't been chosen yet (MIT or LGPL, see the spec).
