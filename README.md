# Quench

Quench is a mod loader for Minecraft: Java Edition, built as an alternative to Fabric, Quilt, Forge and NeoForge. It targets the 26.x line (Java 25), currently 26.3, and aims for fast startup, low memory and CPU use, and mods that keep working across Minecraft updates.

Starting with 26.x, Mojang ships Java Edition unobfuscated, so Quench and its tooling compile against Mojang's jar directly, with no remapping step.

> **Status: early development.** The client and the dedicated server both start through Quench. Mods load, their entrypoints run, their Mixins apply and they can register blocks, items and entities, and crash reports name the mod a crash points at. Removing a mod keeps its blocks, items and entities as placeholders, `/quench leftovers` lists or deletes what a removed mod left behind, and worlds are backed up when their mods change. Mods' assets and data load as built-in packs, and texture atlases, models and shaders are cached between launches. For mod developers, Tongs checks mods as they build, decompiles Minecraft for the IDE, writes IntelliJ and VS Code run configurations, and hot-reloads changes into the running game; [`template/`](template) is a mod to start from. Quench's own API, meant to keep working across Minecraft releases, has types for ids, blocks, items, positions, worlds, entities and servers, events for the server, players and the client, blocks and items registered from data, hooks for the HUD and its status bars, world overlays, tooltips with images and key bindings, worker threads with world snapshots, shared-data interners, and messages between the server and its clients. `/quench profile` shows how much of each tick and frame every mod takes.

## At a glance

- **Release:** `0.1.0-alpha.3`, an early alpha, and the first players can install: it brings [the installer](#installing-quench) and [one-click server joining](#joining-a-modded-server). Few mods run on Quench yet.
- **Minecraft versions:** 26.3, on Java 25. Older versions aren't planned.
- **What it improves:** startup time and memory, measured against vanilla, Fabric, and Fabric with Sodium, Lithium and FerriteCore. The methodology, every run's raw data and the regressions are published in [pustka-sh/quench-benchmarks](https://github.com/pustka-sh/quench-benchmarks). Quench has no rendering optimizations yet.
- **Fabric mods:** Quench doesn't run them, and has no compatibility layer. Mods are built for Quench, with a `quench.mod.json`. Many Fabric mods for 26.x port quickly: [Porting a Fabric mod](docs/porting-from-fabric.md).
- **Installing it as a player:** with [the installer](#installing-quench), into the official Minecraft Launcher, a dedicated server or Prism Launcher. Download `quench-installer-0.1.0-alpha.3.jar` from [the release](https://github.com/pustka-sh/Quench/releases/tag/v0.1.0-alpha.3).
- **Modded servers:** a player joins a Quench server in one click. Quench downloads the server's mods into a folder for that server, checks each file twice, restarts with them and joins; see [Joining a modded server](#joining-a-modded-server).
- **Making a mod:** copy [`template/`](template), and see [Starting a new mod](#starting-a-new-mod).
- **Problems and feedback:** [open an issue](https://github.com/pustka-sh/Quench/issues/new/choose). Problems getting started are fixed first.

## What's here

| Directory | What it is |
| --- | --- |
| [`loader/`](loader) | The Quench loader (`sh.pustka.quench`): launch entries, game class loader and class patching |
| [`installer/`](installer) | The installer: puts Quench into the official launcher, a dedicated server's folder or a Prism Launcher instance; see [Installing Quench](#installing-quench) |
| [`tongs/`](tongs) | Tongs (`sh.pustka.tongs`), the Gradle plugin for Quench mods: sets up Minecraft, checks and runs the mod, and hot-reloads it |
| [`example-mod/`](example-mod) | A test project that uses Tongs and runs the game through Quench |
| [`mods/`](mods) | Real mods on Quench's API alone: [Rubies](mods/rubies), written for it, and [AppleSkin](mods/appleskin) and [Light Overlay](mods/lightoverlay), ported from Fabric; see [Mods on Quench](#mods-on-quench) |
| [`template/`](template) | A mod to start from, as its own Gradle build: an event listener, a block, one Mixin, a CI workflow and a README; see [Starting a new mod](#starting-a-new-mod) |
| [`bench/`](bench) | The benchmark: a harness, a probe agent, one launch profile per configuration it compares, and a generator for test mods. Published results are in [quench-benchmarks](https://github.com/pustka-sh/quench-benchmarks) |
| [`docs/`](docs) | Guides: [porting a Fabric mod](docs/porting-from-fabric.md) |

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

## Installing Quench

The installer puts Quench into the official Minecraft Launcher, a dedicated server's folder, or a Prism Launcher instance. Download `quench-installer-0.1.0-alpha.3.jar` from [the release](https://github.com/pustka-sh/Quench/releases/tag/v0.1.0-alpha.3), or from [maven.pustka.sh](https://maven.pustka.sh/releases/sh/pustka/quench/quench-installer/0.1.0-alpha.3/quench-installer-0.1.0-alpha.3.jar). To build it from this repo instead:

```bash
./gradlew :installer:jar
```

That writes `installer/build/libs/quench-installer-<version>.jar`. It runs on Java 8 or newer, so any Java you already have will do; Minecraft itself still needs Java 25. Double-click it for a window with a tab for each, or run one of the commands below. Each Quench build is for one Minecraft version, 26.3 for now.

- **The official launcher:** `java -jar quench-installer.jar client`.
  - It writes the version `quench-<version>-26.3`, which inherits everything from vanilla 26.3 but starts Quench's main class.
  - It copies Quench, Mixin and ASM into the launcher's `libraries/` folder. The version lists each with its SHA-1 and size, so the launcher checks them.
  - It adds a "Quench 26.3" installation with [Quench's JVM flags](#jvm-flags) to `launcher_profiles.json`, after copying the file to a backup next to it. Installing again points that installation at the new version and keeps what you changed in it, JVM arguments included.
  - `--dir` picks another launcher folder, and `--no-profile` leaves the installations alone. `client --uninstall` takes it all out again, but keeps any jar another version still uses.
- **A dedicated server:** `java -jar quench-installer.jar server --dir <folder>`.
  - It uses the folder's `server.jar`, or downloads the server from Mojang and checks it against Mojang's SHA-1.
  - It unpacks the server and its libraries from Mojang's jar itself, checking each against the SHA-256 the jar lists, so the vanilla server never has to run first.
  - It writes `quench-server.jar`, `run.bat`, `run.sh` and `user_jvm_args.txt`, for your own JVM options. Start the server with a run script, or with `java -jar quench-server.jar nogui` where a server host only takes a jar. On a Java older than 25, the launch jar says which Java it needs.
  - The first start stops at the EULA, as vanilla's does. The installer never accepts it for you.
- **Prism Launcher:** `java -jar quench-installer.jar prism` writes `Quench-26.3.zip`. In Prism, choose Add Instance, then Import, and pick it. The zip carries Quench's component and jars, so importing it needs nothing but Mojang's servers.

### JVM flags

The installer sets JVM flags of its own, each measured with `-Pbench.variants` against what the game gets anyway. Vanilla 26.3 already asks the official launcher for `-Xms2G -Xmx4G`, compact object headers, AlwaysPreTouch, string deduplication and ZGC. Quench's installation keeps all of those but two:

- **G1 instead of ZGC**, with Mojang's own G1 settings, which the launcher uses on old Windows.
- **A 512 MB starting heap** instead of 2 GB. The heap still grows to 4 GB as the game needs it.

Measured on 2026-11-29, against Mojang's defaults on the same machine (Ryzen 7 7700, 32 GB, Java 25.0.1), with the two taking turns:

| | Mojang's defaults | Quench's flags |
| --- | --- | --- |
| Title screen, no mods (7 runs) | 4.69 s | 4.54 s (−3.2%) |
| Title screen, 50 mods (7 runs) | 5.38 s | 5.21 s (−3.2%) |
| Live heap at the title screen, no mods / 50 mods | 153 / 171 MB | 121 / 134 MB (−21% / −22%) |
| Committed heap at the title screen | 2,048 MB | 512 MB |
| In the world, ms per tick (5 runs) | 2.66 ms | 2.39 ms (−10%) |
| In the world, ms per tick, 95th percentile | 6.23 ms | 5.12 ms (−18%) |
| In the world, average FPS | 836 | 860 (+2.8%) |
| In the world, slowest 1% FPS | 174 | 159 (−8%) |
| Live heap after playing | 369 MB | 310 MB (−16%) |

G1 compresses pointers and ZGC doesn't, which is most of the heap difference. Its one cost is the slowest frames: in both in-game sessions, the slowest 1% came out 8–11% lower, about 6.3 ms a frame against 5.8 ms at these frame rates.

- **Not changed:** a heap cap that follows the machine's memory. `-Xmx2G` made ticks 6% slower and world loading 7% slower on this machine, so it waits for measurements on a 4 GB one.
- **Servers:** Mojang sets no flags for the server, so Java picks G1 and a heap of up to a quarter of the memory. The run scripts add compact object headers and string deduplication. Together they took the live heap at startup from 90 to 81 MB (−10%) at the same speed; the headers alone gave −9%. ZGC took 30% more heap and started 2% slower.
- **Class data sharing, opt-in:** `--cds` on any command keeps an archive of the classes Java loads from the class path, about 80–130 MB, in the game folder's `.quench`. It's written as the game first exits, and it took the time to the title screen down 6.5% with no mods and 8.4% with 50, and a server's start down 13%. It isn't the default, because with it Java refuses to start at all alongside a Java agent, and some players use one.

To measure them again, run Quench's flags as variants of the client and server profiles:

```bash
CLIENT="-Xms512M -XX:-UseZGC -XX:+UseG1GC -XX:+UnlockExperimentalVMOptions -XX:G1NewSizePercent=20 -XX:G1ReservePercent=20 -XX:MaxGCPauseMillis=50 -XX:G1HeapRegionSize=32M"
./gradlew :bench:benchmark -Pbench.profiles=quench,quench-mods -Pbench.mods=50 -Pbench.sides=client -Pbench.runs=7 "-Pbench.variants=installer=$CLIENT"
./gradlew :bench:benchmark -Pbench.profiles=quench -Pbench.world=30 -Pbench.runs=5 "-Pbench.variants=installer=$CLIENT"
./gradlew :bench:benchmark -Pbench.profiles=quench -Pbench.sides=server -Pbench.runs=7 -Pbench.acceptEula=true \
  "-Pbench.variants=installer=-XX:+UseCompactObjectHeaders -XX:+UseStringDeduplication"
```

For class data sharing, add `-XX:+UnlockDiagnosticVMOptions -XX:+AllowArchivingWithJavaAgent` to its variant: the benchmark's probe is a Java agent.

The installer never carries any of Minecraft. The official launcher downloads the game itself, and the installer downloads the server from Mojang on the machine it sets up.

## Joining a modded server

A player with Quench joins a Quench server with mods the way they join any server: they click Join. If their game doesn't have the server's mods, Quench shows what the server needs, downloads it into a folder for that server, checks each file twice, restarts the game with those mods, and joins.

**What the player sees:**
- **The server list:** hovering over a Quench server's player count shows its mods, such as "Quench: 3 mods, 2.1 MB to download", or "downloaded" once they're in its folder.
- **After Join:** if the game's mods aren't the server's, it leaves at once and shows the server's mods: each with its version, size and source, then the total. **Download and join** starts it; Cancel goes back.
- **Hosts besides Modrinth:** the player has to tick "Trust downloads from `<host>`" before Download works, once per host. Trusted hosts are kept in `quench/trusted-sources.json`, and taking one out of the file untrusts it.
- **Later visits:** a game that already runs the server's mods joins as usual. Otherwise the screen offers a restart, and downloads only what changed.

**For a server's owner:**
- **Nothing to set up for Modrinth mods.** As the server starts, Quench asks Modrinth, in one request, which project and version each mod's SHA-512 belongs to, and keeps the answers in `.quench/cache/modrinth.json`. A hash Modrinth didn't know is asked about again after a day.
- **Mods that aren't on Modrinth,** which is every Quench mod until Modrinth has a Quench loader tag, need a URL in `config/quench/sources.json`. Quench checks the `.sha512` file next to each URL against the jar as the server starts, and warns if it doesn't match:

  ```json
  {
    "modrinth": true,
    "urls": {
      "examplemod": "https://maven.pustka.sh/releases/sh/pustka/quench/example-mod/1.0.0/example-mod-1.0.0.jar"
    }
  }
  ```

  That URL is real. The example mod is published there as `sh.pustka.quench:example-mod:1.0.0`, built from 1f4614b, so a server can try joining with it. Its `mods/` folder needs that exact jar, whose SHA-512 starts `90e67325`; a jar built from a changed checkout won't match.
- **What players need:** every mod whose `environment` is `*`. Server-only mods never go to players, and client-only mods don't load on a server.
- **The log** says what players get as the server starts, such as "Players who join need 3 mods from this server (2.1 MB): 2 from Modrinth, 1 from maven.pustka.sh", and warns about any mod they couldn't download.

**What's checked:**
- **Twice per file:** every file must match the SHA-512 the server gives and its source's. For Modrinth, that's the hash Modrinth publishes, and the file's URL comes from Modrinth's API, never from the server, so a server can't send arbitrary jars. For another host, it's the `.sha512` next to the jar, which Maven repositories publish. A mismatch stops the download and names the file.
- **Hosts:** HTTPS only, apart from the player's own machine, which the tests use.
- **What a server sends:** mod ids, file names, hashes and sizes are checked before anything is downloaded. A file name can't hold a folder, and a download can't run past the size the server gave.
- **Before the restart:** Quench checks that the server's folder resolves as a launch would: dependencies, versions, and no mod for both sides the server doesn't have. A problem shows on the screen instead of stopping the next launch.

**Where it all is:**
- **A server's mods:** `quench/servers/<address>/mods`. Its `profile.json` records the files Quench put there, so files you add yourself, such as a client-only minimap, are kept. Worlds, options and resource packs stay shared.
- **The restart:** the game starts itself again with the same Java, JVM flags, class path and arguments, plus `-Dquench.profile=<address>` and `--quickPlayMultiplayer <address>`, then exits. The new game waits for the old one to close before it loads. The arguments hold the player's session, so they're never logged.

**Checked** by the installer's `JoinTest` (`-Pinstaller.gameTests=true`), the milestone's gate end to end:
- **The setup:** the installer sets up a real 26.3 server with the example mod, which a loopback host serves, and a clean launcher folder.
- **The run:** the client starts the way the official launcher would start it, and joins by quick play. A test agent ticks the trust box, which turns Download on, and presses it.
- **The result:** the restarted game was in the world 12 s after the press, with the mod, and the server logged the join.
- **A trap it found:** Minecraft's own launch arguments include `-XX:StackShadowPages=32`, which leaves the JDK's process reaper threads too little stack. `ProcessHandle.onExit()` then never completes, so the new game polls the old one instead of waiting on it.

**Why the status response only has a summary:** it's capped at 32,767 characters, server icon included, and Forge hit that cap with big packs. So it carries a fingerprint of the server's mod list, and the full list comes at the start of the configuration phase, before registries sync.

**Not yet:**
- **Launchers:** the restarted game isn't the process the launcher started. The official launcher closes once the game starts, by default, so that doesn't matter there. Prism shows the instance as stopped, and its log window stops showing the game's output; the game still writes `logs/latest.log`.
- **Vanilla clients** on a server with mods get no clear message yet.
- **Proxies:** one manifest for a whole network, through Relay, comes next.

`-Dquench.join=false` turns all of it off, on either side.

## Starting a new mod

[`template/`](template) is a complete mod, built on its own rather than as part of this repo's build: an event listener and a block on [Quench's API](#quenchs-api), and a Mixin. Copy the folder to start one. Its [README](template/README.md) covers:
- building and running it, IDEs, and hot reload;
- renaming it;
- what ties a mod to one Minecraft version.

It gets Quench and Tongs from [maven.pustka.sh](https://maven.pustka.sh), Pustka's Maven repository: `sh.pustka.quench:quench` and the `sh.pustka.tongs` plugin, both pinned to the `0.1.0-alpha.3` release, from its `releases` repository. So does the template's CI workflow, so it needs no secrets. Builds of `main` between releases are published as `0.1.0-SNAPSHOT`, to `snapshots`. A copy of the template outside this repo built, ran its mod through Quench, and hot-reloaded a change to it into the running client. Built against 0.1.0-alpha.2 from maven.pustka.sh alone, its Mixin logged its line at the title screen, its client welcomed the player who joined, and its block came last in the Building Blocks tab and drew with its texture, placed in the world and in the player's hand.

Publishing to maven.pustka.sh takes a Reposilite token with write access. Give it as the Gradle properties `pustkaUsername` and `pustkaPassword`, or as a `<server>` with the id `pustka` in Maven's `~/.m2/settings.xml`:

```bash
./gradlew :loader:publishQuenchPublicationToPustkaRepository :tongs:publishAllPublicationsToPustkaRepository
```

`-SNAPSHOT` versions go to `snapshots`, and others to `releases`. To try changes in the template without publishing them, run `./gradlew :loader:publishToMavenLocal :tongs:publishToMavenLocal`. Then add `mavenLocal()` above the Pustka repositories in the template's `settings.gradle.kts` and `build.gradle.kts`.

## Tests

```bash
./gradlew test :tongs:test
```

The loader's tests run against a small fake game jar built from [`loader/src/fakeGame`](loader/src/fakeGame), so they don't need Minecraft. Its classes have the same shape as the vanilla code Quench patches. They run with Quench's jar as a Java agent, as dev runs with hot reload do, so they can redefine classes.

Tongs' tests run on Java 25. They compile small mods against stand-ins for Quench's API, Mixin and the game, and one decompiles a tiny jar with Vineflower.

```bash
./gradlew :installer:test
```

The installer's tests run the built jar on Java 8, the oldest Java it's built for. They install into scratch launcher and server folders, and check what a launcher reads: the version, the jars' hashes, the launcher's profiles, the launch jar's class path and the Prism zip. With the server Tongs has downloaded, the installer sets up a server folder, and the server starts through the launch jar on Java 25 up to the EULA, which nothing accepts.

Two more tests open game windows, so they run only with `-Pinstaller.gameTests=true`:
- **The title screen:** one starts the client from the installed version, resolved through vanilla's version the way the launcher does it, and waits for the title screen.
- **Joining:** `JoinTest` joins a modded server from a clean install, as described in [Joining a modded server](#joining-a-modded-server). Its server runs in offline mode in `loader/build/join-test/server`, and that folder is the one place a test accepts Minecraft's EULA.

Joining's own unit tests in the loader run against a stand-in on the loopback address, for Modrinth's API and a Maven host, so no test asks the real Modrinth.

## Benchmarks

```bash
./gradlew :bench:benchmark -Pbench.acceptEula=true
```

This times Minecraft starting up three ways, all with no mods: vanilla, through Quench, and through Fabric Loader. A fourth profile adds 200 generated mods, or any other count ([Startup with mods](#startup-with-mods)). It measures what the spec's success metrics define:
- **Client:** from process start to the title screen, the moment the loading overlay is gone.
- **Server:** from process start to the "Done" line.

Each profile gets one warm-up run, then 10 measured runs. The profiles take turns, in a new random order each round, so none always runs first or right after the same other one. Each run also records:
- CPU time
- the live heap (what a full GC leaves, counted by a class histogram)
- non-heap memory
- classes loaded
- timestamps for each startup phase: Minecraft's `main`, the resource reload, and, on the server, `initServer`

Mojang's online services are made unreachable during runs. The dev account can't sign in, so its lookups only wait on the network, which used to add anywhere from nothing to over 3 seconds per client run. With the services cut off, they all fail at once. The report goes to `bench/build/reports/bench/report.md`, and every run's raw numbers to `results.json` next to it. The report links three charts in `charts/` beside it: every run of every profile, the startup phases, and the runs in the order they launched, which shows anything that drifted during the session. `results.json` also records the session's conditions, so its numbers can be published as they are:
- the commit Quench was built from
- the order seed
- the machine: CPU, RAM, OS build, GPUs with driver versions, display mode and power plan
- each profile's exact launch command
- a SHA-256 of every jar on each profile's classpath and in its mods folder

Published results with their charts, the methodology behind them and a script that runs the whole protocol are in [pustka-sh/quench-benchmarks](https://github.com/pustka-sh/quench-benchmarks).

| Option | Default | What it does |
| --- | --- | --- |
| `-Pbench.runs=N` | 10 | Measured runs per profile |
| `-Pbench.profiles=vanilla,quench` | `vanilla,quench,fabric` | Which launch profiles to compare |
| `-Pbench.sides=client` | `client,server` | Which sides to benchmark |
| `-Pbench.histograms=true` | off | Also writes each run's full class histogram next to its result, for finding what takes up the heap |
| `-Pbench.cold=true` | off | Cold start: deletes every loader's caches in the game directories (`.quench`, `.fabric`) before each run. The OS file cache stays warm |
| `-Pbench.onlineServices=true` | off | Lets the game reach Mojang's online services, so network latency is included |
| `-Pbench.jvmArgs="-Dx=y ..."` | none | Extra JVM flags for every run, separated by spaces, for diagnostics |
| `-Pbench.variants="g1=-XX:-UseZGC -XX:+UseG1GC;..."` | none | JVM flags to measure: each variant, `name=flags`, separated by `;`, runs every profile again with those flags added, as `<profile>+<name>`, taking turns with it. The report compares each variant with its profile. `{profile}` in a flag becomes the variant's name, for files of its own |
| `-Pbench.world=30` | off | Client runs go on into a singleplayer world and play it for this many seconds; see [In-game benchmark](#in-game-benchmark) |
| `-Pbench.seed=N` | random | Seeds the order profiles take within each round, to repeat a session's order. The seed used is printed and recorded |
| `-Pbench.order=fixed` | shuffled | Runs the profiles in the order `bench.profiles` lists them, every round |
| `-Pbench.acceptEula=true` | off | Writes `eula=true` into the benchmark servers' folders, which accepts the [Minecraft EULA](https://aka.ms/MinecraftEULA). Without it, server benchmarks stop and explain why |

Game windows open and close during client runs, so leave the machine alone while it works.

Every run is launched with exactly the command Tongs would use: `clientLaunchSpec` and `serverLaunchSpec` write it to JSON instead of running it. A small Java agent ([`bench/src/main/java/sh/pustka/quench/bench/probe`](bench/src/main/java/sh/pustka/quench/bench/probe)) records the measurements at the marker and then ends the process. It works the same way whichever loader runs the game, so comparing another loader only needs another launch profile next to [`bench/vanilla`](bench/vanilla) and [`bench/quench`](bench/quench).

The [`bench/fabric`](bench/fabric) profile starts the game the way Fabric's installer sets it up for the official launcher. It uses vanilla's arguments plus the libraries and main classes from Fabric's own launcher profile for that version. Fabric Loader 0.20.1 is pinned so results stay comparable over time.

Two more profiles keep the comparison fair:
- **[`bench/fabric-optimized`](bench/fabric-optimized):** `bench/fabric` set up the way an optimizing player would set it up, with Fabric API, Sodium, Lithium and FerriteCore. They come from Modrinth, pinned to exact versions in [`bench/mods`](bench/mods/build.gradle.kts), and each file is checked against its SHA-512 before use. ModernFix has no 26.3 build. The server gets the same mods in its own `run/server/mods` folder, and Fabric skips Sodium there, since Sodium is client-only.
- **[`bench/quench-vanilla-fade`](bench/quench-vanilla-fade):** `bench/quench` with vanilla's 2 s loading-screen fade, set with `-Dquench.loadingScreen=vanilla`. Quench fades out in 0.3 s instead, so this profile shows how much of Quench's lead to the title screen is the shorter fade.

### Startup with mods

```bash
./gradlew :bench:benchmark -Pbench.profiles=quench,quench-mods,fabric,fabric-mods -Pbench.sides=client
```

The [`bench/quench-mods`](bench/quench-mods) profile is `bench/quench` with 200 generated mods in its `mods` folder. [`bench/mods`](bench/mods) writes them from a template mod, each under a package of its own. A mod has:
- 10 blocks, each with its item, blockstate, block model and texture
- 5 items, each with a generated item model and a texture with a transparent edge
- 40 classes it loads as it starts, as a real mod loads its registries, handlers and config
- 3 Mixins: one into every block's constructor, one into the title screen, and one into each client tick

That's 3,000 blocks and items, 3,000 textures, 9,000 classes and 600 Mixins, in 24 MB of jars. The same settings write the same bytes, so the mods only change when the template or the settings do, and the loader's caches stay warm between runs.

[`bench/fabric-mods`](bench/fabric-mods) is `bench/fabric` with the same mods built for Fabric Loader, by `:bench:mods:generateFabricMods`. [`bench/fabric-optimized-mods`](bench/fabric-optimized-mods) adds Sodium, Lithium and FerriteCore to that, from `:bench:mods:generateOptimizedFabricMods`. They have the same classes, assets and Mixins, but each has a `fabric.mod.json` in place of its `quench.mod.json`, and its entrypoint implements Fabric's `ModInitializer`, whose `onInitialize()` is the same. Fabric API 0.166.2 sits beside them, since Fabric mods need it for their assets and data to load, and every Fabric pack has it. Every Fabric profile starts the same pinned Fabric Loader, from [`fabric-launch.gradle.kts`](bench/fabric/fabric-launch.gradle.kts).

| Option, on `generateMods`, `generateFabricMods` and `generateOptimizedFabricMods` | Default | What it is |
| --- | --- | --- |
| `-Pbench.mods=N` | 200 | How many mods |
| `-Pbench.mods.blocks=N` | 10 | Blocks per mod |
| `-Pbench.mods.items=N` | 5 | Items per mod |
| `-Pbench.mods.classes=N` | 40 | Classes each mod loads as it starts |

To measure another count, pass it to the benchmark itself, such as `-Pbench.mods=50`. Each mods profile generates its mods as it's set up for a run, so generating them in a separate command first doesn't stick: the benchmark generates the default 200 again. A smaller count writes the same first mods byte for byte, so counts compare directly.

Measured on the same machine as above, 2026-11-14, client to the title screen, medians, with all six taking turns. The 50 mods are the 200-mod set's first 50:

| | No mods | 50 mods | 200 mods |
| --- | --- | --- | --- |
| Quench, warm start, 5 runs | 4.55 s | 5.26 s | 6.79 s |
| Fabric 0.20.1, warm start, 5 runs | 8.75 s | 11.66 s | 13.97 s |
| Quench, cold start (`-Pbench.cold=true`), 3 runs | 5.11 s | 6.03 s | 7.85 s |
| Fabric, cold start, 3 runs | 8.76 s | 12.31 s | 14.63 s |
| Quench, process start → Minecraft's `main`, warm | 0.62 s | 0.80 s | 0.94 s |
| Fabric, process start → Minecraft's `main`, warm | 1.06 s | 1.58 s | 1.69 s |
| Quench, `main` → resource reload, warm | 2.79 s | 3.25 s | 4.48 s |
| Fabric, `main` → resource reload, warm | 4.57 s | 6.83 s | 8.99 s |
| Quench, live heap at the title screen | 153 MB | 171 MB | 219 MB |
| Fabric, live heap at the title screen | 232 MB | 277 MB | 331 MB |
| Quench, CPU time | 21.6 s | 24.8 s | 28.7 s |
| Fabric, CPU time | 31.8 s | 45.1 s | 49.5 s |

- **The 20-second budget:** Quench stays well inside it at every mod count, warm or cold. 200 mods use about a third of it.
- **Against Fabric:** with 50 or 200 mods, Quench reaches the title screen in about half of Fabric's time, warm or cold. It holds a third less heap there and uses 40–45% less CPU.
- **Fabric API:** on its own, it costs Fabric 1.58 s of startup, 27 MB of heap and 2,439 classes, measured in a second session with only Fabric API in Fabric's mods folder. On top of it, Fabric's 50 mods add 1.25 s and 17 MB, against Quench's 0.71 s and 17 MB.
- **The fade:** about 1.7 s of the gap at every count is the loading screen. Quench's [fast startup](#fast-startup) fades the logo out over 0.3 s, while vanilla's fade, which Fabric keeps, takes 2 s.
- **Where mods cost Quench:** 50 mods add 0.18 s before Minecraft's `main` and 200 add 0.32 s. Part of that is paid once, such as starting Mixin, which Quench skips when no mod has Mixins. The rest comes before the resource reload, as mods' classes load, their Mixins apply and their blocks and items register. Each mod adds about a third of a megabyte to the live heap.

On 2026-11-07, before the class cache, 200 mods took 10.82 s warm and 11.16 s cold. The very first launch then, with every cache empty and nothing in the OS's file cache, took 12.3 s. The [transform cache](#transform-cache), [unchecked signatures](#minecrafts-signed-jar), [fast startup](#fast-startup) and the [memory](#memory) work have since taken 4 s off the warm start with 200 mods.

Measured again on 2026-11-27, after [Quench's API](#quenchs-api) went in, with the transform cache fix below. Each figure is the median of 5 warm runs after 2 warm-up runs, client to the title screen. There were two sessions, one with no mods and 50 mods and one with 200, each with Quench and Fabric taking turns.

| | No mods | 50 mods | 200 mods |
| --- | --- | --- | --- |
| Quench, warm start | 4.66 s | 5.36 s | 6.63 s |
| Fabric 0.20.1, warm start | 8.53 s | 10.91 s | 13.26 s |
| Quench, live heap at the title screen | 153 MB | 171 MB | 220 MB |
| Fabric, live heap at the title screen | 232 MB | 277 MB | 332 MB |
| Quench, CPU time | 22.1 s | 24.1 s | 29.3 s |
| Fabric, CPU time | 31.3 s | 42.5 s | 47.6 s |

- **The API's gate:** with 50 mods, Quench reaches the title screen in 5.36 s, well inside the 20-second budget. It holds 38% less heap than Fabric (171 MB against 277 MB) and uses 43% less CPU.
- **Against 2026-11-14:** Quench starts as fast as it did then. The 2026-11-14 build took turns with today's in the same sessions and came out within 0.1 s of its own figures from then. Fabric, the same pinned build, came out 0.2–0.8 s faster than on 2026-11-14, so that difference is drift between sessions.
- **A cache that never hit:** before the fix, Quench came out 0.3–0.6 s slower than the 2026-11-14 build, and 4–7 MB heavier.
  - **When:** a bisect over every commit since put the whole difference on the API's first commit.
  - **Why:** its 15 patches that make Minecraft's classes implement the API came from a `Map.copyOf`, and such a map's order changes from one JVM to the next. The [transform cache](#transform-cache)'s key covered the patches in that order, so it changed on almost every launch. Each launch then started with an empty cache, and found, read and patched every class again.
  - **What it cost:** about half a second more class loading, counted over all threads, most of it before the resource reload. HotSpot's own counters put it in the class loader's Java code, not in defining or linking classes.
  - **The fix:** the patches now keep their order, and the cache key lists patches by class, so the order the list was put together in can't change it again.

| Same sessions, warm start | No mods | 50 mods | 200 mods |
| --- | --- | --- | --- |
| The 2026-11-14 build | 4.65 s | 5.31 s | 6.75 s |
| Before the fix | 4.98 s | 5.61 s | 7.31 s |
| With the fix | 4.66 s | 5.36 s | 6.63 s |
| `main` → resource reload: before, then with the fix | 3.05 → 2.73 s | 3.49 → 3.24 s | 4.90 → 4.29 s |
| Live heap at the title screen: before, then with the fix | 158 → 153 MB | 176 → 171 MB | 227 → 220 MB |

### In-game benchmark

```bash
./gradlew :bench:benchmark -Pbench.world=30 -Pbench.runs=5
```

With `-Pbench.world=<seconds>`, client runs don't stop at the title screen. Each one starts straight into a singleplayer world with quick play, and plays it for that many seconds from the moment the world loading screen closes. Meanwhile the camera turns one full circle along the horizon, so every run renders the same views. Then the game ends the way a player quitting does, which saves the world. The report goes to `bench/build/reports/bench-world/report.md`, with charts of every run's in-world numbers and of the milliseconds per tick in launch order.
- **The same world for every profile:** the first time, the harness plays the vanilla server's world for 60 s. That world is only a level.dat with the benchmark seed, which the server benchmark creates, so those 60 s generate the terrain in view. They also fix the time at noon and the weather clear, and turn off random mob spawning, so every profile's world holds the same 127–130 entities from start to end. The result is kept in `bench/build/bench-world`, and every profile starts each benchmark from a copy of it, at the same spot.
- **A game folder of its own:** each profile plays in `run-world` next to its usual game folder, with the same mods. The settings these runs need never touch startup runs: a 1280×720 window, no frame cap or VSync, no pausing or slowing down when the window loses focus, view and simulation distance 12, and music off.
- **What it measures:** the time from process start to being in the world, the world load itself, average FPS and the FPS of the slowest 1% of frames, the 99th-percentile frame time, the integrated server's milliseconds per tick, CPU time while playing, and the live heap after playing.
- **Every tick:** `-Pbench.jvmArgs=-Dquench.probe.ticks=true` writes each run's ticks to `<run>.json.ticks.csv`: when each one started, how long it took, the server thread's CPU cycles in it and the processors the server and render threads ran on (on Windows), and every 200 ticks the number of entities. Adding `-Dquench.probe.phases=true` also times the tick's parts: chunk work, random ticks, chunk loading and saving, entities, block entities and the network.
- **Stuck runs:** a run that hasn't finished in time gets its threads dumped before it's killed. One that isn't in the world 40 s after quick play also logs what the client is waiting for.

Measured on the same machine as above, 2026-11-13, 30 s in the world, medians. The profiles took turns, 5 runs each:

| | Vanilla | Quench | Fabric 0.20.1 |
| --- | --- | --- | --- |
| Process start → in the world | 9.47 s | 6.67 s | 9.80 s |
| World load | 3.20 s | 2.40 s | 3.19 s |
| Average FPS | 870 | 870 | 866 |
| FPS of the slowest 1% of frames | 215 | 237 | 214 |
| 99th-percentile frame time | 2.33 ms | 2.05 ms | 2.41 ms |
| Milliseconds per tick | 2.54 ms | 2.76 ms | 2.44 ms |
| Milliseconds per tick, 95th percentile | 7.29 ms | 6.86 ms | 7.57 ms |
| CPU time while playing | 67.9 s | 66.6 s | 69.0 s |
| Live heap after playing | 465.8 MB | 369.4 MB | 462.5 MB |

- **Joining a world:** Quench is in the world 2.8 s sooner than vanilla and 3.1 s sooner than Fabric. The world load itself takes a quarter less time, since the integrated server's classes come from the transform cache too. In an earlier session, Quench with 200 mods was still in the world sooner than vanilla with none.
- **Playing:** average FPS matches vanilla's, while Quench's slowest frames are its best of the three, and it uses the least CPU. So Quench costs nothing per frame.
- **Memory:** after playing, Quench holds 20% less than Fabric and 21% less than vanilla, the spec's target; see [Memory](#memory) for what changed.
- **Ticks:** the integrated server's ticks take Quench longer on average, 0.1–0.4 ms in every round, while its slowest 5% are faster than vanilla's. Quench runs none of its own code in a tick, so this isn't work it adds:
  - **Where:** timing the tick's parts puts all of it in the random-tick loop, which visits every section of every loaded chunk. Chunk loading, entities, block entities and the network cost the same as vanilla's. The JIT compiler compiles that loop identically for both, inlining included.
  - **Only with ZGC:** these profiles run with ZGC. With G1 instead, Quench's ticks match vanilla's to within 1%, run after run. With ZGC, vanilla's random ticks come out faster than with G1 every time, and Quench's only in some runs. That points at where the collector puts the freshly loaded chunks in memory, which the loop reads all over every tick.
  - **Fixed as the world loads:** logging ZGC's collections over 12 runs, each run's random-tick time settles within its first few seconds in the world and then holds to the end. No collection after joining shifts it beyond the second-to-second noise, minor or major. The collections around the world load also look the same in Quench's fast and slow runs: in its slowest and fastest, the last collection before joining came 1.0 and 0.9 s before it, and the first one after came at 2.1 and 2.0 s, with 338 and 343 MB live. So it isn't how much the collector does, or when.
  - **Ruled out:** compiled code, a full collection after joining, which core the server thread runs on, and each of Quench's features switched off on its own. Joining the world 3 s later, as late as vanilla does, still left 3 of 6 runs slow. What's left is finer than the collector's logs show, such as which objects end up next to each other in memory. Pinning that down needs the CPU's cache and TLB miss counters.

With the mods from [Startup with mods](#startup-with-mods), measured 2026-11-14 with Quench and Fabric taking turns, 5 runs each, 50 and 200 mods in separate sessions. The worlds are the benchmark world, with a mod list that already names their mods, as a world played with them would, so Anneal makes no backup:

| | Quench, 50 mods | Fabric, 50 mods | Quench, 200 mods | Fabric, 200 mods |
| --- | --- | --- | --- | --- |
| Process start → in the world | 7.29 s | 12.92 s | 8.95 s | 15.44 s |
| World load | 2.37 s | 3.27 s | 2.43 s | 3.32 s |
| Average FPS | 892 | 893 | 885 | 887 |
| FPS of the slowest 1% of frames | 239 | 222 | 234 | 210 |
| Milliseconds per tick | 2.78 ms | 2.45 ms | 2.48 ms | 2.73 ms |
| CPU time while playing | 66.1 s | 67.3 s | 68.4 s | 69.2 s |
| Live heap after playing | 386.6 MB | 506.2 MB | 431.3 MB | 559.6 MB |

- **Memory:** after playing, Quench holds 24% less than Fabric with 50 mods and 23% less with 200, so the spec's 20% target holds with mods too.
- **Joining:** Quench is in the world 5.6 s sooner with 50 mods and 6.5 s sooner with 200, and its world load takes about a quarter less time.
- **Ticks:** they vary from run to run on both loaders, as described above. With 50 mods, Quench's were slower than Fabric's: 3 of 5 runs took 2.78–2.85 ms and 2 took 2.39–2.43 ms. With 200 mods they were faster, and in an earlier session every Quench run with 50 mods came in at 2.32–2.59 ms. So mods don't settle the tick gap either way.

The in-game benchmark found a bug on its first runs. Fast startup's loading screen fade could start below zero on the client's clock, which starts near zero, so the loading screen never closed. That happened in 6 of 41 launches straight into a world; fast startup now never starts the fade below zero.

Almost all of what the mods add happens between Minecraft's `main` and the resource reload, on the main thread, while Mixin starts, Minecraft bootstraps and the mods' entrypoints run. Profiled with JFR, the mods' extra time there is roughly:
- **Reading their classes:** a third, inflating each from its jar.
- **Mixin applying their 600 Mixins:** a quarter.
- **Their own code:** a fifth, registering blocks and items and running their classes' setup.
- **Finding classes across 200 jars:** a tenth.

Reading Minecraft's own classes from its compressed, signed jar was also about a seventh of the main thread's work before the reload, with or without mods. The [transform cache](#transform-cache) now serves every class from one uncompressed, memory-mapped file instead, which cut the warm start with 200 mods to 9.94 s. Mixin's start used to seed SecureRandom on the main thread for its first random UUID, about 40 ms; Quench now seeds it on another thread as soon as it knows a mod uses Mixin.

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
    // generateEntrypoints = true // see Build-time checks
    // matchSourceLines = true // for mods; see Minecraft's sources
    // hotReload = true // for mods; see Hot reload
    // enhancedHotReload = true
    // jetbrainsRuntime = file("...") // a JetBrains Runtime to use for it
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
| `processModMetadata` | Checks `quench.mod.json` and the Mixin configs, and writes the `quench.mod.json` that goes in the mod, with every entrypoint listed ([Build-time checks](#build-time-checks)). `classes`, and so `jar` and the run tasks, depend on it |
| `genSources` | Decompiles Minecraft so IDEs show its sources, and makes copies of its jars whose line numbers match them ([Minecraft's sources](#minecrafts-sources)). Done once per Minecraft version |
| `genIntellijRuns`, `genVsCodeRuns` | Write IntelliJ IDEA or VS Code run configurations for the client and the server ([IDE run configurations](#ide-run-configurations)) |
| `reload` | Swaps the rebuilt mod into the game it's running in, without a restart ([Hot reload](#hot-reload)). With `--continuous`, it rebuilds and swaps on every save |

### Minecraft's sources

```bash
./gradlew genSources
```

Minecraft 26.x ships unobfuscated, so readable sources only take decompiling, with no remapping. `genSources` decompiles the client jar with [Vineflower](https://github.com/Vineflower/vineflower), the decompiler Fabric Loom and NeoForge use, and keeps the result in `~/.gradle/caches/tongs`, shared by every project. It runs once per Minecraft version; after that it only checks the sources are there. On the benchmark machine, 26.3's client took 33 s, into 7,301 source files, with no warnings or errors from Vineflower.
- **In the IDE:** the sources jar sits next to the jar it describes in Tongs' local Maven repository, so IntelliJ and VS Code attach it the way they attach any library's sources. Reload the Gradle project after the first `genSources`.
- **IntelliJ:** importing or reloading the project runs `genSources` as part of the import, so there's nothing to run by hand.
- **Matching lines:** decompiled code is laid out differently from Mojang's, so a debugger stopped in Minecraft's code would point at the wrong line of the sources. So `genSources` also makes a copy of the client jar with each line number rewritten to where that line landed in the sources, using the line map Vineflower reports. Mods then compile and run against that copy, and breakpoints in Minecraft's code land where they should.
  - **Only the line numbers change:** each is rewritten in place in the class file, so everything else stays exactly as Mojang compiled it. Mojang's signature files are left out, since its classes no longer match them; Quench doesn't check signatures anyway.
  - **The server:** its classes are the client's, byte for byte, so `runServer` gets the same treatment from the client's line map, the first time it runs after `genSources`.
  - **Who gets them:** mods, meaning projects with a `quench.mod.json`. Others, such as the benchmark's launch profiles, keep Mojang's jars exactly as they are, so timings stay comparable. `tongs { matchSourceLines = false }` turns the copies off for a mod too.
- **Updating:** a new Minecraft version, or a Tongs that brings a newer Vineflower, makes the sources again; the stamp in `~/.gradle/caches/tongs/sources/<version>/` says what they were made with. Vineflower's warnings are in `vineflower.log` there.
- **Checked:** in the line-mapped 26.3 jar, `DedicatedServer.initServer` starts at line 167 of the decompiled `DedicatedServer.java`, the method's first statement, and goes on to 182 and 183, its next two.

### Hot reload

```bash
./gradlew reload --continuous
```

While the game runs from `runClient`, `runServer` or an IDE run configuration, `reload` swaps the rebuilt mod into it, without a restart. With `--continuous`, Gradle rebuilds on every save and swaps the result in, so a change shows up in the game a few seconds after saving it. `reload` reaches every game the project started, client and server.
- **Code:** changed classes are redefined in place with the JVM's class redefinition, through the same Quench patches and Mixins they were first defined with, so the next call runs the new code.
- **Mixins:** Mixin reads a changed Mixin class again, and the classes it targets are made anew with it, so an `@Inject` handler's new body runs in vanilla's code too.
- **Bigger changes:** a plain JVM only swaps method bodies. So the dev runs use a JetBrains Runtime with `-XX:+AllowEnhancedClassRedefinition`, which also takes new and removed fields and methods, lambdas, and new classes.
  - **Which one:** `tongs { jetbrainsRuntime = ... }` if it's set. Otherwise one already on this machine: IntelliJ IDEA's own, Toolbox's, or one IntelliJ or Gradle downloaded. Otherwise Gradle's toolchains download one, about 600 MB, once; the template's settings have the resolver for that.
  - **The collector:** its enhanced redefinition works only with G1 or Serial, so dev runs of the client use G1 instead of the ZGC Mojang's arguments ask for. Players' games are unaffected.
  - **Without it:** `enhancedHotReload = false` runs the toolchain's JVM, and a change it can't take swaps nothing and says what it would need, such as "adds the method lambda$crashIfAsked$0, a lambda's body".
- **Assets and data:** a changed asset reloads the client's resources, as F3+T does; changed data reloads the server's data packs, as `/reload` does, on a dedicated server or a singleplayer world's.
- **Event listeners:** a changed listener runs its new code once swapped. When `quench.mod.json` changes only in its listeners, as Tongs' index does when one is added or removed, every listener is bound again; see [Events](#events).
- **What it can't do:** the rest of `quench.mod.json`, and Mixin configs, are read only as the game starts, so a change to them says to restart. A deleted class stays loaded until then too. Content registered straight into vanilla's registries can't be registered again once they've frozen.
- **The IDE's own HotSwap:** IntelliJ's debugger, or VS Code's, can swap classes too. Quench sees those swaps and gives them its patches and Mixins, as when the class was defined. Only `reload` re-applies a changed Mixin, since the debugger can't swap a Mixin class.
- **In the IDEs:** `genIntellijRuns` writes a "Hot Reload" Gradle configuration that runs `reload --continuous`, and `genVsCodeRuns` adds a background task that does.

How it works: Tongs starts the game with Quench's jar as a Java agent (`-javaagent`) and `-Dquench.hotReload=true`. Quench then listens on a port on this machine, and writes the port and a token to `.quench/dev/hot-reload.json` in the game directory, which `reload` reads. Only mods' dev runs get any of this, by default; `hotReload = false` turns it off. The installed game never has it.

The dev runs also keep the mod being developed out of the [transform cache](#transform-cache): its classes are read from its build folders every time and never cached. So rebuilding it no longer starts a fresh cache for all of Minecraft's classes.

Checked in the example mod, without restarting the game:
- **Client:** a Mixin handler's new log line, and a new method with a lambda in a mod class, both ran when the title screen opened again. A changed language file reloaded the resources.
- **Dedicated server:** a new method and lambda swapped in, its Mixin was applied again to `DedicatedServer`, and a changed loot table reloaded the data packs.

### IDE run configurations

Each IDE gets a client and a server configuration, named after the project, such as "example-mod Client". They launch the game through Quench with the mod being developed, exactly as `runClient` and `runServer` do: the same main class, JVM flags, game arguments, Java and folders. They're made from launch specs that `clientIdeLaunchSpec` and `serverIdeLaunchSpec` write without building anything, so an IDE import never waits on compiling the mod or fails because it doesn't compile.
- **IntelliJ IDEA:** importing or reloading the Gradle project writes them into `.idea/runConfigurations`, or run `./gradlew genIntellijRuns`.
  - **Debugging:** they're plain Application configurations on the module's classpath, so IntelliJ's debugger and its HotSwap work as for any program.
  - **Before each launch:** Gradle's `classes` builds the mod and checks it, and the client's also runs `downloadAssets`.
  - **The server:** IntelliJ's module classpath is the client's, so the server configuration takes the client jar off it and puts Mojang's server jar on, as `runServer` has.
  - **Where:** the root project's `.idea`, and a subproject's own `.idea` too if it was opened on its own.
- **VS Code:** run `./gradlew genVsCodeRuns`, which adds the configurations to `.vscode/launch.json` and, for building first, a task to `.vscode/tasks.json`.
  - **The command:** each configuration carries its whole command, classpath included, since VS Code's Java debugger takes it as given.
  - **Your own entries:** configurations and tasks with other names are kept. Comments in those files don't survive the rewrite.
  - **Opening it:** open the root project's folder, which has `gradlew`, with the Java extensions installed, so VS Code imports the Gradle build and finds Minecraft's sources.

Both run the mod from Gradle's build folders, so build with Gradle, which the configurations do before each launch, rather than an IDE's own compiler. Paths in them are this machine's, so neither folder belongs in version control; `.vscode` is in this repo's `.gitignore`.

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
  - Listing them is optional with Tongs: it adds every class that implements one of these interfaces as it builds the mod; see [Build-time checks](#build-time-checks).
- **`depends` and `breaks`:** map mod ids to versions. Besides mod ids, `minecraft`, `quench`, `quench-api` and `java` are built in.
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

### Quench's API

`sh.pustka.quench.api` is meant to keep working across Minecraft releases. It never names Minecraft's classes, so a mod that uses only the API depends on `"quench-api": "0.1.x"` rather than on a Minecraft version, and shouldn't need a rebuild when Minecraft updates. Mods can still use Minecraft's classes and Mixins as well; Tongs then marks them as tied to one version (see [Build-time checks](#build-time-checks)).

So far it has the types the rest of the API is built on, [events](#events), [blocks and items as data](#blocks-items-and-entities) with behaviors, [rendering hooks](#rendering-hooks), [worker threads](#worker-threads), [shared data](#shared-data) and [messages](#messages). The [tick profiler](#tick-profiler) times what each mod's listeners, blocks, items and jobs take.

| Type | What it is |
| --- | --- |
| `Quench` | Quench's and Minecraft's versions, the side, the running server, the loaded mods, and the game and `config` folders |
| `QId`, `QTag` | Ids such as `minecraft:stone`, and block and item tags such as `minecraft:logs` |
| `QBlock`, `QBlockState`, `QProperty` | Kinds of block, blocks as placed, and the properties their states vary by |
| `QItem`, `QItemStack`, `QFood` | Kinds of item, stacks of them, and what eating one does: its food, saturation and effects |
| `QPos`, `QMutablePos`, `QDirection` | Block positions, and the six directions |
| `QWorld`, `QServerWorld`, `QDifficulty` | A dimension as the client or the server sees it, with its difficulty and the heights blocks can be at; the server's can be changed |
| `QEntity`, `QLivingEntity`, `QPlayer`, `QHand` | Entities, ones with health and effects, players with their food, and their hands |
| `QServer` | The dedicated server, or singleplayer's, and its game rules |
| `QClient` | The game client, and the world and player it shows |
| `HudCanvas`, `WorldOverlay`, `QKeyBinding` | Drawing on the HUD and in the world, and key bindings; see [Rendering hooks](#rendering-hooks) |
| `Workers`, `Job`, `WorldSnapshot` | Work on worker threads, handed back to the server or client thread; see [Worker threads](#worker-threads) |
| `SharedData`, `Interner` | One copy of equal immutable values; see [Shared data](#shared-data) |
| `MessageType` | Messages between the server and its clients; see [Messages](#messages) |

```java
QBlock ruby = QBlock.of("examplemod:ruby_block");
QBlockState lamp = QBlock.of("minecraft:redstone_lamp").defaultState();
QProperty<?> lit = QProperty.of(lamp.block(), "lit").orElseThrow();
lamp.cycle(lit).get(lit); // true

QFood apple = QItemStack.of(QItem.of("minecraft:golden_apple"), 1).food().orElseThrow();
apple.nutrition();           // 4, and 9.6 saturation, with regeneration II for 5 s and absorption
player.canEat(apple);        // true: golden apples can be eaten with a full food bar
server.booleanRule(QId.of("minecraft", "natural_health_regeneration"));   // true, as /gamerule has it
```

- **No wrappers:** Quench's patches make Minecraft's own classes implement these interfaces. A `QBlockState` is Minecraft's `BlockState`, and a `QPos` its `BlockPos`, so they cost nothing to pass around and compare with `==` or `equals` as Minecraft's do.
- **The adapter:** each interface's methods call Quench's adapter for this Minecraft version, in `sh.pustka.quench.impl.adapter`. When Minecraft changes, Quench updates the adapter, and the API stays as it is. 26.3 already needs it in places:
  - Exhaustion has no getter in 26.3, so the adapter reads the field itself.
  - `facing` and other properties whose values are Minecraft's own types show those values by name, such as `"north"`.
- **Checked against Minecraft:** a test reads 26.3's jar for any of the vanilla classes' methods with an API method's exact name and descriptor, since vanilla's would run instead. It finds 12, such as `BlockState.isAir()` and `ItemStack.count()`, and each does what the API documents. Another test checks that the API's classes name nothing of Minecraft's.
- **Every patch, checked too:** `RealGamePatchesTest` runs each of Quench's patches on 26.3's jar and fails for any whose code it doesn't find. On a new Minecraft version, it lists every patch to update, where the game itself only logs a warning.
- **When:** blocks, items and their properties can be looked up from the `main` entrypoint on. Item stacks can't be made until just after it, since Minecraft gives items their details as its registries freeze.
- **Threads:** use worlds, entities and players from their own thread: the server thread on the server, the main thread on the client. On the server, reading a block in a chunk that isn't loaded loads it first, as in vanilla.

### Events

A listener is a static method marked `@Listen`, with one parameter: the event it listens to.

```java
public final class ExampleListeners {
    @Listen(priority = Priority.EARLY)
    static void onBlockBreak(BlockBreakEvent event) {
        if (event.state().is(rubyBlock) && event.player().mainHandItem().isEmpty()) {
            event.cancel();
        }
    }

    @Listen
    static void onTick(ServerTickEvent.End event) {
        ticks++;
    }
}
```

| Event | When |
| --- | --- |
| `ServerStartingEvent`, `ServerStartedEvent` | A server starts loading its worlds; they're loaded and its first tick is next |
| `ServerStoppingEvent`, `ServerStoppedEvent` | A server starts stopping; its worlds are saved and closed |
| `ServerTickEvent.Start`, `.End` | Around each server tick |
| `WorldTickEvent.Start`, `.End` | Around each dimension's tick, inside the server's |
| `PlayerJoinEvent`, `PlayerLeaveEvent` | A player is in the world; a player is about to be saved and removed |
| `BlockBreakEvent` | A player is about to break a block, once vanilla has checked they may. Cancellable |
| `BlockBrokenEvent` | A player broke a block: it's gone, and its drops come next |
| `BlockUseEvent`, `ItemUseEvent` | A player right-clicks a block, or uses an item in the air. Cancellable |
| `EntityDeathEvent` | A mob, animal or player dies, before its loot drops |
| `ClientTickEvent.Start`, `.End` | Around each client tick, in menus too |
| `ClientWorldJoinEvent`, `ClientWorldLeaveEvent` | The client gets a world or is done with one, including moving between dimensions |
| `ClientSectionChangeEvent` | A 16-block section of the client's world changed: a block in it or next to it, its light, or its chunk arriving. Often while chunks load, so listeners note the section and redo their work later |
| `HudRenderEvent`, `HudBarEvent`, `WorldOverlayEvent`, `ItemTooltipEvent` | Drawing on the HUD, by its status bars and in the world, and adding to tooltips; see [Rendering hooks](#rendering-hooks) |

Server events fire on singleplayer's built-in server too. Client events only fire on the client: their listeners aren't even loaded on a dedicated server.

- **Found as the mod builds:** Tongs lists every `@Listen` method in the built `quench.mod.json`, so Quench never looks through a mod's classes; see [Build-time checks](#build-time-checks). At startup, Quench binds each one with `LambdaMetafactory`, so calling it is a direct call to the method. Listeners can be private.
- **Order:** by `priority`, from `EARLIEST` to `LATEST`, then in mod load order.
- **Cancelling:** a listener can cancel an event that allows it. Later listeners are then skipped, unless they set `receiveCancelled = true`. A cancelled block break leaves the block, and the player's client is told it's still there.
- **Nothing allocated:** each thread reuses its event objects, so firing one allocates nothing. Don't keep an event once the listener returns: copy what you need out of it.
- **Nobody listening:** an event with no listeners has no dispatcher, so its hook in vanilla's code is a field read and a branch.
- **Crashes:** a listener that throws is named in the crash, as `Example Mod (examplemod) crashed in its listener com.example.ExampleListeners.onTick for End`, and the crash report blames its mod.
- **Hot reload:** a changed listener runs its new code once swapped. Adding or removing one, or changing its event or priority, changes the built `quench.mod.json`; `reload` then binds every listener again, without a restart.

The spec's event dispatch metric is 1M dispatches to 10 listeners with no allocation. `EventDispatchTest` binds 10 listeners as the game does and fires the server tick hook 1M times: 34.6 ns per dispatch, about 3.5 ns per listener, and 0 bytes allocated.

The example mod listens to most of these. With `-Dexamplemod.demo=events`, a player joining breaks the block under them, then tries to break a ruby block by hand, which its listener cancels.

### Rendering hooks

The first rendering hooks are for the client's HUD and its status bars, overlays in the world, tooltips and key bindings:

```java
@Listen
static void onHud(HudRenderEvent event) {
    HudCanvas canvas = event.canvas();
    canvas.fill(2, 2, 120, 22, 0x80000000);
    canvas.text("Example Mod", 22, 8, 0xFFFFD700);
}

@Listen
static void onFoodBar(HudBarEvent.Post event) {
    if (event.bar() == HudBarEvent.Bar.FOOD) {
        event.canvas().text("5.0", event.right() + 3, event.top() + 1, 0xFFFFCC33);
    }
}

@Listen
static void onWorldOverlay(WorldOverlayEvent event) {
    event.overlay().box(pos, 0xFFFF55FF);
    event.overlay().text("Here", x, y, z, 0xFFFFD700);
}

@Listen
static void onTooltip(ItemTooltipEvent event) {
    if (event.stack().is(ruby)) {
        event.add("Too hard to break by hand", 0xE04050);
        event.addImage(52, 18, (canvas, x, y) -> canvas.item(lamp, x, y));
    }
}
```

- **The HUD:** `HudRenderEvent` fires each frame after Minecraft's own HUD, except while F1 hides it or a world is loading. Its `HudCanvas` draws in the GUI's scaled pixels:
  - text, filled rectangles and items;
  - sprites from the GUI's atlas, tinted or see-through with a color;
  - part of a sprite, as a bar that fills up is drawn;
  - part of a texture that isn't a sprite, such as a mod's sheet of icons;
  - anything at another scale, such as smaller text.
- **Status bars:** `HudBarEvent.Pre` and `Post` fire around the health and food bars as Minecraft draws them, with where the bar's icons are: its left and right edges, its top, and how far apart rows of hearts are. Mods draw under a bar in `Pre` and over it in `Post`, lined up with its icons, and cancelling `Pre` leaves Minecraft's bar out. A bar Minecraft doesn't draw fires neither, such as food in creative mode. `QClient.hudTicks()` is the HUD's own tick count, which its animations go by, such as the hearts shaking when health is low.
- **The world:** `WorldOverlayEvent` fires each client tick in a world, and draws lines of any width, block outlines and text in world coordinates. What it draws shows until the next tick's replaces it. Underneath, these are Minecraft 26.3's own gizmos, its debug drawing, which it draws every frame whether or not a debug screen is on.
- **Tooltips:** `ItemTooltipEvent` adds lines to the end of an item's tooltip, in any color, and images, which the tooltip makes room for and which draw each frame it shows. `QClient.textWidth(text)` says how wide text is, to size an image with text in it. An item that hides its tooltip doesn't fire the event, as Minecraft hides the tooltip outside creative mode. `QClient.isShiftDown()` and `isControlDown()` say whether a player holds Shift or Control, such as for a tooltip's details.
- **Key bindings:** `QKeyBinding.register("key.examplemod.toggle_hud", 71, "examplemod:example")` from a client entrypoint adds a binding that players can change in Controls, under its own category. `wasPressed()` says whether it was pressed since it was last asked, and `isHeld()` whether it's down now. Keys are GLFW's key codes: 71 is G. The binding's name and its category, `key.category.examplemod.example`, are translated from the mod's language file.

These are the client's alone: listeners to them aren't bound on a dedicated server, and `QKeyBinding.register` throws there. The example mod draws in the HUD corner, which its G key binding shows or hides:
- a line with the held item;
- a bar that fills every 5 seconds, from part of the experience bar's sprite;
- half-size text.

By the status bars, it draws the player's saturation beside the food bar and a see-through heart beside the hearts. The ruby block's tooltip gets a line, an image of a ruby lamp, the block and a diamond, and a hint to hold Shift. With `-Dexamplemod.demo=events`, it also outlines blocks around the player and takes a screenshot after three seconds in a world, with the ruby block's tooltip drawn over the HUD.

### Worker threads

Heavy work, such as searching, pathfinding or processing data, can run on Quench's worker threads instead of holding up the server's ticks or the client's frames. Worlds aren't safe to use from another thread, so a worker reads a snapshot taken first, and the result comes back to the server thread to change the world:

```java
WorldSnapshot area = world.snapshot(center.offset(-16, -16, -16), center.offset(16, 16, 16));
Workers.submit(() -> countSolid(area))          // on a worker thread
       .thenOnMain(count -> player.sendMessage(count + " blocks around you"));   // back on the server thread
```

- **Snapshots:** `QWorld.snapshot(from, to)` copies the blocks, light and biomes of the area's 16-block sections, as Minecraft keeps them packed, so it's quick; any thread can read the copy. It copies only chunks already loaded, never loading any, and it's taken on the world's own thread.
- **Minecraft's own rules on a worker:** a snapshot answers with Minecraft's rules, run on the copy:
  - how tall a block's collision shape is, how tall it's outlined, and whether its collision covers a whole face, as a carpet covers its bottom;
  - whether a mob of a given type could stand on a block to spawn, such as a zombie, which can't on glass, leaves or a bottom slab;
  - the biome, blended where biomes meet as Minecraft blends them.

  With `QBlockState.hasFluid()` and `isPowerSource()`, that's what working out where mobs can spawn takes.
- **Handing back:** `thenOnMain` runs on the thread that submitted the job, the server's or the client's, at its next chance. `onFailure` gets what a job threw; without one, the failure is logged naming the mod, and the game carries on. `cancel()` stops a job, and its callbacks don't run.
- **The pool:** half as many threads as the machine has cores, at least one, below the game's own threads' priority; `-Dquench.workers=N` sets how many. It starts with the first job, so a game where no mod submits any has no worker threads.
- **Counted:** each job's time counts toward the mod that submitted it, for the [tick profiler](#tick-profiler).

The example mod's demo counts the blocks around a player who joins, on a worker, and the dark places a zombie could spawn. In its test run, the 35,937 blocks were counted on `Quench Worker-1`, and the player was told 22,228 were solid from the server thread. The snapshot found the biome to be `minecraft:forest`, as the world itself does.

### Shared data

`SharedData` keeps one copy of equal immutable values instead of thousands:

```java
private static final Interner<Shape> SHAPES = SharedData.weakInterner();
shape = SHAPES.intern(shape);
```

- **Interners:** a weak one keeps a value only while something else uses it, for values that come and go; a strong one keeps every value, for a fixed set. Values must be immutable and compare by what they hold, as records do. Both are safe from any thread.
- **Shared by every mod:** `SharedData.list`, `map` and `string` give the one unmodifiable copy with those contents, the same one any other mod gets.
- **Counted:** each interner belongs to the mod that made it, with how many values it holds and how many copies it saved, for the [tick profiler](#tick-profiler)'s report.

### Messages

Mods send their own messages between the server and its players' clients, for what Minecraft doesn't send by itself. Each kind is a `MessageType`, declared as the mod starts, with how a message is written and read back:

```java
record Greeting(String text, QPos pos) {}

static final MessageType<Greeting> GREETING = MessageType.of(QId.of("examplemod", "greeting"),
        (message, out) -> out.writeString(message.text()).writePos(message.pos()),
        in -> new Greeting(in.readString(), in.readPos()));

GREETING.onClient(greeting -> show(greeting.text()));        // in the client's entrypoint
GREETING.send(player, new Greeting("Welcome", player.blockPos()));   // on the server
```

- **Both ways:** `send(player, message)` from the server and `sendToServer(message)` from a client, from any thread. `onClient` and `onServer` say what each side does with them, on its main thread.
- **Written as they're sent:** on the sending thread, so a message holds what was true then. The other side reads it on its main thread, just before its handler gets it. Values can be booleans, bytes, ints, longs, floats, doubles, text, ids, positions, UUIDs and byte arrays.
- **Through Minecraft's own networking:** each message is one of Minecraft's custom payloads, under its type's id. A client or a server without the type drops the message, as vanilla ones do, so sending to them costs only the bytes.
- **Limits and failures:** up to 1 MiB from the server and 32 KiB from a client, as Minecraft allows. A message that can't be read, or whose handler throws, is logged naming the mod and dropped, so a player's message never stops the server.

The example mod's server greets each player who joins with where they are, and the player's client thanks it back. In its test run, a client joined the dedicated server over a real connection: it read "Welcome, Dev", at (-361, 65, 361) in minecraft:overworld, on its render thread, and the server got the thanks on its own thread.

### Blocks, items and entities

Blocks and items are data: a content file, which `quench.mod.json` names under `"content"` (one file, or a list). The example mod's adds a block and a lamp:

```json
{
  "blocks": {
    "ruby_block": {
      "strength": [3.0, 6.0],
      "item": {"tab": "minecraft:building_blocks", "after": "minecraft:emerald_block"}
    },
    "ruby_lamp": {
      "copy": "minecraft:redstone_lamp",
      "properties": {"lit": "boolean"},
      "default": {"lit": false},
      "light": {"lit=true": 15},
      "behavior": "com.example.RubyLamp",
      "item": {"tab": "minecraft:redstone_blocks", "after": "minecraft:redstone_lamp"}
    }
  }
}
```

What a block can set:

| Field | What it does |
| --- | --- |
| `copy` | Starts from another block's settings, such as `minecraft:stone` |
| `strength` | Hardness, or `[hardness, blast resistance]` |
| `sound`, `color` | A sound type and map color by Minecraft's names, in lowercase: `metal`, `color_red` |
| `light` | A light level, or levels by state, such as `{"lit=true": 15}` |
| `requiresTool`, `randomTicks` | Drops only with the right tool; gets random ticks, as crops do |
| `properties`, `default` | What its states vary by, `"boolean"` or `[min, max]`, and their values in the state it's placed in |
| `behavior` | A class implementing `BlockBehavior` |
| `item` | Its item's settings, below, or `false` for none |

What an item can set:

| Field | What it does |
| --- | --- |
| `stack`, `durability` | How many stack, or how many uses it has |
| `tool` | `{"kind": "axe", "material": "diamond", "damage": 5.0, "speed": -3.0}`; a material of the mod's own takes `durability`, `speed`, `attackDamageBonus`, `enchantability`, `incorrectFor` and `repairWith` |
| `fireResistant`, `rarity` | Survives lava; `common`, `uncommon`, `rare` or `epic` |
| `behavior` | A class implementing `ItemBehavior` |
| `tab`, `after` | The creative tab it shows in, and the item it follows there; without `after`, it goes at the end |

- **Behaviors:** a `BlockBehavior` can react when a player uses the block, when it's placed, when a neighbor changes, to random ticks, and when something walks on it. An `ItemBehavior` can react when the item is used, in the air or on a block. Both take the API's types, so a behavior keeps working across Minecraft releases. Quench makes one of each per block or item, with its public no-argument constructor.
- **When:** every mod's content registers just before Minecraft's registries freeze, in mod load order and then each file's own, before any mod's `main` entrypoint runs. So the order never depends on which mod's code runs first, and entrypoints can look up any mod's blocks.
- **Properties:** a property with the same name and range as one of Minecraft's, such as `lit`, is Minecraft's own, so vanilla code that checks a block for `lit` finds it on the mod's block too. That's also why a copied redstone lamp's light works.
- **Problems:** Tongs checks content files as the mod builds, with Quench's own reader, and checks each behavior class. It warns about a block or item without its blockstate or item model file. What only the game knows, such as Minecraft's sound names or a block to copy, is checked as the game starts: every problem in a mod's files is listed at once, naming the mod, and the game stops.
- **Loot:** a block drops what its loot table says, from `data/<mod>/loot_table/blocks/`, as in vanilla; without one, it drops nothing.

Mods can still register straight into vanilla's registries from their `main` entrypoint, as the example mod does for its entity. That ties the mod to its Minecraft version, since it uses Minecraft's classes. Minecraft numbers every block state once, when its `Blocks` class loads, and chunk packets carry those numbers, so Quench numbers the states of blocks registered after that, in registry order. Without that, the first chunk holding a mod's block would disconnect the client.

Entity types have no content files yet; the example mod adds `examplemod:ruby_marker`, an invisible entity that only holds a number. Its tracking range is 0, like vanilla's marker, so it never reaches the client. An entity that does would need a client renderer, and Quench has no way to register one yet. Vanilla would log "No data fixer registered" as an error for every mod's entity type; Quench skips that check outside the `minecraft` namespace.

### Assets and data

A mod's `assets` and `data` folders work as they do in a resource pack and a data pack. Quench loads each mod's as a built-in pack named `mod/<id>`, from its jar, or in development from its resources folder.
- **Always on:** the packs sit just above vanilla's, in the order mods load. Resource packs and a world's own data packs still go on top, so they can override what a mod adds.
- **Where they show:** `/datapack list` shows `[mod/examplemod (mod)]`.
- **The example mod:** it has its ruby block's texture, model, item model and name in `assets/examplemod`, and loot tables in `data/examplemod`. Its ruby lamp's models use vanilla's redstone lamp textures. It also adds the ruby block to vanilla's `#minecraft:mineable/pickaxe` tag from `data/minecraft`.

Quench's own pack, `quench`, has the placeholders' model and texture.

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
- **Caching:** the transform cache holds every class as it is before Mixin, and the Mixin classes themselves. Mixins are applied again on every launch, to classes that come from the cache.
- **Configs:** each mod's config is read from that mod's own jar, without searching every jar for it. A file Mixin asks for that no jar has is searched for only once; Mixin asks for its default refmap, `mixin.refmap.json`, once per config that names none. With 200 mods, Mixin's 400 lookups went from 49 ms to 16 ms.
- **Mod ids in stack traces:** as Fabric Loader does, Quench tags each config with its mod's id. Methods a mod injects are then named for it, such as `handler$zza000$examplemod$onInit`, and a crash report can tell whose they are.

A mod that uses Mixins counts as tied to one Minecraft version: Mixins patch Minecraft's own classes and methods by name, and any release can change them.

### Build-time checks

Tongs' `processModMetadata` task checks a mod as it builds, so mistakes show up in the build rather than when the game starts. It fails the build listing every problem at once:

```
> Quench can't load this mod because of 3 problems:
    - quench.mod.json: the client entrypoint com.example.ExampleClnt isn't a class in this mod or on its classpath
    - com.example.mixin.TitleScreenMixin.examplemod$onInit: @Inject's method "initt" isn't a method of net.minecraft.client.gui.screens.TitleScreen; did you mean "init"?
    - com.example.mixin.Helper is in the Mixin package com.example.mixin of examplemod.mixins.json, and Mixin won't let anything load a class there unless it's one of the config's Mixins; move it to another package
```

- **`quench.mod.json`:** read by the Quench version the mod is built against, with the same code the game uses, so the build applies exactly the game's rules. It's the processed file, after any `processResources` expansion.
- **Entrypoints:**
  - **Checked:** each listed class must exist, implement its kind's interface, and be a public class with a public constructor that takes no arguments, since that's how Quench creates it. Nested classes are written with `$`, as Quench loads them by name.
  - **Found:** every other class of the mod that implements one of the three interfaces is added to its kind's list, after the listed ones. A class Quench couldn't create, or one for a side the mod's `environment` excludes, is left out with a warning. `tongs { generateEntrypoints = false }` turns this off.
- **Mixin configs:** each config `quench.mod.json` lists must be in the mod's resources and read as Mixin reads it.
  - **Settings:** `package` is required, and `compatibilityLevel` must be a Java version such as `JAVA_25`. A key Mixin doesn't know, which it would silently ignore, is a warning.
  - **Mixin classes:** each one listed must be a class of the mod with `@Mixin`, and its targets must exist in Minecraft or on the mod's classpath, unless it's `@Pseudo`.
  - **Injectors:** the `method` of each `@Inject`, `@Redirect`, `@ModifyArg`, `@ModifyArgs`, `@ModifyVariable` and `@ModifyConstant`, and MixinExtras' injectors, must name a method a target declares, by name or name and descriptor. Wildcards and regular expressions aren't checked. With `require = 0`, a miss is only a warning.
  - **The Mixin package:** Mixin refuses to load any other class whose name starts with a config's package, so such a class is an error. A Mixin's own nested classes are fine.
  - **Unlisted Mixins:** a class with `@Mixin` that no config lists is a warning, since it's never applied.
- **Listeners:** every method marked `@Listen` is listed, with its event and priority, in place of whatever `quench.mod.json` had under `listeners`. Quench binds exactly these.
  - **Checked:** a listener must be static and take one parameter, one of Quench's events, and return nothing; anything else is an error. Asking for cancelled events of an event that can't be cancelled is a warning.
  - **Client events:** a mod whose `environment` is `server` gets no listeners for client events, with a warning.
  - **Listed classes:** `quench.mod.json` may still name listener classes, as the spec's example does. Each must exist, and one with no `@Listen` methods is a warning.
- **Content files:** each file `quench.mod.json` names under `content` must be in the resources, and pass Quench's own reader. Each behavior class must exist, implement `BlockBehavior` or `ItemBehavior`, and be public with a public constructor that takes no arguments. A block without `assets/<mod>/blockstates/<name>.json`, or a block or item without `assets/<mod>/items/<name>.json`, is a warning, since it would show as a missing model.
- **Tied to a Minecraft version:** a mod with Mixins, or with a class that uses any of Minecraft's or Mojang's classes, gets `"versionLocked": "26.3"`, the version it built against. The build says why, such as `com.example.ExampleMod uses net.minecraft.core.Registry`.
  - **What counts:** the classes a class file names anywhere: those it uses, and those in its descriptors, generic signatures and annotations. A string that only looks like a class name doesn't count.
  - **Running on another version:** Quench still loads such a mod, and logs a warning naming it, since it may break there.
  - **Only the API:** a mod that uses nothing but `sh.pustka.quench.api` and the JDK gets no `versionLocked`. Tongs also drops one written by hand.

The checked `quench.mod.json` is written to `build/tongs/mod/` and takes the place of the one in the resources, in the jar and in `runClient` and `runServer`. Quench reads only that file to find a mod's entrypoints and listeners, never the mod's classes: that's the spec's build-time index.

The checks run in a worker process on the mod's own Java, 25 for Minecraft 26.x, which Quench's classes and the JDK's Class-File API need. Gradle keeps that process for later builds.

## Mods on Quench

[`mods/`](mods) holds real mods that use only Quench's API, so they keep working across Minecraft releases. Tongs finds nothing of Minecraft's in them, and doesn't tie them to a Minecraft version.

The three also run together: in singleplayer, and with a client joining the dedicated server over a real connection. The server leaves Light Overlay out, since it's client-only. In the test runs:
- Rubies' axe felled a birch on the server.
- AppleSkin's saturation showed on the client's food bar.
- Light Overlay's crosses drew.

Neither side logged an error.

### Rubies

[`mods/rubies`](mods/rubies) is written for Quench: rubies, a block of ruby, a ruby lamp, and a ruby axe that fells whole trees.

- **Mostly data:** its blocks and items are in [`rubies.content.json`](mods/rubies/src/main/resources/rubies.content.json), the axe with a tool material of the mod's own, and its recipes, loot tables and tags are data files. Its code is the lamp's behavior and two listeners.
- **The lamp:** right-clicking it turns it on or off, with light 15 while it's lit.
- **The axe:** breaking a log with it breaks every log of the same kind joined to it, as long as at least 4 leaves that grew there touch them. A house of logs stays standing. A worker thread finds the tree in a snapshot of the blocks around it, and the server thread breaks its logs. Each log wears the axe by one use, for as long as the player still holds it.
- **Recipes:** 8 redstone around a diamond make 2 rubies, 9 rubies make a block, and 4 rubies around a redstone lamp make a ruby lamp. The axe is crafted as vanilla's are.

`./gradlew :mods:rubies:runClient` plays with it. With `-Drubies.demo=fell`, each player who joins gets a ruby axe, breaks the nearest tree's trunk with it, and finds a lit ruby lamp and a block of ruby beside them. In the test run, Dev broke a birch log, and the axe felled the 5 logs above it.

### AppleSkin

[`mods/appleskin`](mods/appleskin) is [AppleSkin](https://github.com/squeek502/AppleSkin) by squeek502, ported from its Fabric version for 26.3 (3.0.10, commit 66fcdb8). It shows food values in tooltips, saturation and exhaustion on the food bar, and what the food in hand would give back: food, saturation, and an estimate of the health it restores.

- **Upstream's code where it could stay:** its packages, classes and drawing are AppleSkin's own, with Quench's API in place of Minecraft's classes and Fabric API.
- **What its Mixins became:**
  - Its Mixins into the HUD are `HudBarEvent` listeners: `Pre` draws exhaustion under the food bar, and `Post` the rest. `ClientTickEvent.Start` makes the icons flash.
  - Its tooltip Mixins are `ItemTooltipEvent.addImage`.
  - Its Mixins into the server player and player list are `ServerTickEvent.End` and `PlayerJoinEvent`.
- **What Fabric API's parts became:**
  - Its network payloads are three `MessageType`s: saturation and exhaustion, sent as they change, and whether health regenerates naturally, which the health estimate needs.
  - Food values, effects, difficulty and the game rule come from `QItemStack.food()`, `QPlayer`, `QWorld` and `QServer`.
- **Kept apart from the player:** upstream writes what the server sends into the client player's food data. The API doesn't set that, so the port keeps the values itself, and forgets them outside a world.
- **Settings:** in `config/appleskin.json5`, as on Fabric. The port reads and writes the file itself, since Jankson isn't there, so a file from Fabric still reads.
- **Left out:** the settings screens (Mod Menu, Cloth Config, Configured) and their translations, the REI and JEI tooltip integrations, the lines on the F3 screen, and AppleSkin's API for other mods, which no mod on Quench uses yet.
- **New in Quench for it:** `QClient.textWidth`, to size the tooltip image with its "x12" text, and tooltips an item hides staying empty, which upstream checked for itself.

Its tests cover the settings file and the health estimate. `./gradlew :mods:appleskin:runClient` plays with it. With the example mod's jar in its run folder's `mods` and the game started with `-Dexamplemod.demo=food`, each player comes in hungry and hurt, holding cooked beef, and two screenshots go to `run/screenshots`. In the test runs:
- **In singleplayer:** the food bar showed the 1.5 exhaustion and the saturation, and drumsticks and hearts flashed for what the beef gives. The beef's tooltip image is 49 by 20.
- **On the dedicated server:** with natural regeneration off, no hearts flashed, since beef then restores no health. Minecraft never sends exhaustion, so the exhaustion shown came through AppleSkin's message.

### Light Overlay

[`mods/lightoverlay`](mods/lightoverlay) is [Light Overlay](https://github.com/shedaniel/LightOverlay) by shedaniel, ported from its Fabric version for 1.21.6 (12.0.0, commit 1eb139b), the newest upstream has. F7 shows where monsters can spawn around the player, with a cross on each block they could spawn on:
- red where it's dark;
- yellow where a little light from blocks reaches;
- blue where the sky lights it, so it's dark only at night.

Its settings can show the light levels as numbers instead.

- **Worked out on Quench's workers:** Light Overlay works in chunks 16 blocks wide and 32 tall, nearest first. Upstream reads the live world from a thread pool of its own. The port takes a snapshot of each chunk on the client's thread and works it out on Quench's workers, and the result comes back to the client's thread.
- **What its Minecraft and Fabric parts became:**
  - Its Mixin into the network connection, which queued chunks again as packets changed blocks or light, is `ClientSectionChangeEvent`.
  - Its render pipeline is `WorldOverlayEvent` lines, drawn once a client tick, and its numbers are text that faces the camera rather than lying on the ground.
  - Its key is a `QKeyBinding`.
  - Its spawn check, which uses an entity type made up with `Unsafe`, is `WorldSnapshot.canSpawnOn` with a zombie's rules.
- **Changed by the port:**
  - Chunks aren't picked by whether they're in view, since the API has no view frustum.
  - A chunk that changes while it's being worked out is worked out again, since its snapshot is from before the change.
- **Left out:** the Forge and NeoForge versions, the settings screen and its Mod Menu entry, the F3 lines, and mushroom biomes from other mods, as the API has no biome tags. Its settings stay in `config/lightoverlay.properties`.
- **New in Quench for it:** a width for `WorldOverlay.line`, `WorldSnapshot.isFaceFull` for the number mode, and `QWorld.minY()` and `maxY()`.

The port's [README](mods/lightoverlay/README.md) lists what it changed, as upstream's license asks. With the example mod's jar in its run folder's `mods` and the game started with `-Dexamplemod.demo=overlay`, singleplayer presses F7, then places a torch where the player looks. Screenshots are taken before and after the torch. In the test runs:
- **Crosses:** blue crosses lay on the grass and sand in daylight, and the torch's light cleared them. That came through `ClientSectionChangeEvent` and a fresh worker job.
- **Numbers:** the number went from a dark red 0 to a dark green 12.
- **Without caching:** worked out on the client's thread each tick, as upstream does, the crosses showed and cleared the same way.

## World safety: Anneal

Without a loader's help, removing a mod destroys what it added: the next time their chunks load, Minecraft turns its blocks into air and drops their block entities, its items vanish from chests, inventories and the ground, and its entities are skipped for good. Anneal, Quench's world safety, prevents that:
- **Block placeholders:** as a chunk loads, each block whose mod isn't installed becomes a `quench:placeholder` block. Its block entity keeps the original block state and the original block entity's data, such as a modded chest's items.
  - Placeholders can't be broken in survival, pushed by pistons or blown up, and drop nothing.
  - They draw as a dark block with an orange frame and a question mark, from Quench's own resources, so they stand out from both real blocks and Minecraft's missing texture. Placeholder items look the same.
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

## Crash reports

When the game crashes, Quench works out which mod the crash points at and says so at the top of the crash report:

```
---- Minecraft Crash Report ----
// Shall we play a game?
// Quench: Example Mod (examplemod) crashed while running the server. Update it or remove it.
```

Its System Details list every mod loaded, and what points at which:

```
	Quench Mods: 1 mod
		examplemod 1.0.0: Example Mod, from C:\...\example-mod\build\classes\java\main
	Suspected Mods: Example Mod (examplemod)
		Example Mod (examplemod)'s code: com.example.ExampleMod.crashIfAsked
		Example Mod (examplemod)'s Mixin, injected into net.minecraft.server.dedicated.DedicatedServer.handler$zza000$examplemod$onInitServer
```

How it decides, going through the exception, its causes and what it suppressed, from where it was thrown:
- **Strong evidence:** a mod's own class in the stack, a Mixin handler the mod injected, or the mod's entrypoint failing.
- **Weak evidence:** a vanilla class that a mod's Mixin changed. The mod may have broken it, or may only have been there.
- **Quench's own code** counts only when it's nearer the error than any mod's, since Quench runs mods' entrypoints and hooks into vanilla all the time.
- **The verdict:** with exactly one mod under strong evidence, that mod is named. Otherwise the report says it can't tell and lists the candidates, nearest the error first. With no mod involved, it says so.

On the client, a window opens as the game exits. It shows the verdict, with buttons to copy the full report, open the crash reports and logs folders, and turn the mod off.
- **Turning a mod off** renames its jar to end in `.disabled`, which Quench doesn't load, and the window says how to undo it. It's only offered for a jar in the mods folder.
- **Its own process:** the window runs separately, since the game's process is ending and runs headless. `-Dquench.crashWindow=false` leaves it out.

The example mod crashes on purpose to try this out: `-Dexamplemod.crash=init` in its main entrypoint, `title` in its title screen Mixin, or `server` in its dedicated server Mixin.

A listener that throws, or one Quench can't bind, is strong evidence too: Quench names the mod and the listener, as it does for an entrypoint.

Not done yet: restarting the game without the mod, since the launcher starts it, and blaming a listener that ran just before a crash in vanilla code.

## Tick profiler

`/quench profile` shows how much of each server tick, and each frame on the client, every mod takes. It runs for 10 seconds, or `/quench profile <seconds>` for 1 to 300. It needs gamemaster permission (level 2), as `/gamemode` does, so in singleplayer, cheats must be on. The report goes to the chat and to a file in `.quench/profiles` in the game folder. This one is from the example mod's demo, 3 seconds in singleplayer just after joining:

```
Quench profile: 3.1 s, 64 server ticks taking 12.73 ms each on average
Server thread, per tick, the most first, from 60 samples:
  Minecraft and Java: 100.0% of samples
  Example Mod (examplemod): 0.029 ms in listeners, 0.000 ms in blocks and items; 0.0% of samples
    its slowest listener: com.example.ExampleListeners.onWorldTick, 0.018 ms per tick
Render thread, per frame over about 184 frames, from 94 samples:
  Minecraft and Java: 97.9% of samples
  Example Mod (examplemod): 0.130 ms in listeners, 0.000 ms in blocks and items; 2.1% of samples
    its slowest listener: com.example.ExampleListeners.onHud, 0.084 ms per frame
```

- **Timed exactly:** each mod's listeners, its blocks' and items' behaviors, and its jobs on worker threads. While a session runs, Quench swaps listeners and behaviors for copies that time themselves, and puts the plain ones back when it ends, so nothing is timed while no session runs. Using a block or an item, and stepping on a block, also happen on the client, and that time counts on the render thread.
- **Sampled:** for what Quench doesn't call itself, such as Mixins, Java Flight Recorder looks at the server and render threads every 10 ms. A sample counts toward the mod nearest the top of the stack, by its own classes or a Mixin handler it added. Quench's own code counts toward the mod it was working for, such as a HUD canvas drawing for a listener, and toward Quench only when no mod is below it. Samples see only Java code, so a frame's time in the graphics driver isn't in them. A few seconds give a few dozen samples, so for small shares, profile for longer.
- **Ticks:** the tick time is the server's own record of each tick that ran during the session.
- **Mods with nothing measured,** such as ones whose listeners didn't run, are counted at the end of each section.
- **Also in the report:** each mod's time on worker threads, and what its [shared-data](#shared-data) interners hold.

On a dedicated server, the report has no render thread. If the Java running the game has no Flight Recorder, the report says so and has only what was timed.

## Memory

Vanilla keeps some things for the whole session that a game seldom or never uses. Quench builds or keeps them leaner, and the game behaves exactly as before:
- **Data fixers:** they upgrade worlds, options and structures saved by older versions. Vanilla builds every schema and fix since 2013 on the main thread as the game starts, and keeps them, about 40 MB. Data saved by this version needs none of it: the fixer gives it back as it is. Quench builds them the first time something older needs upgrading, the way vanilla does, and logs why, for example "Built Minecraft's data fixers in 233 ms, to open a world from data version 4700". Until then, the file fixer, which moves an old world's files when their layout changed, is a stand-in, since a world saved by this version never needs it. Vanilla also checks that each of its entity and block entity types is in the data fixer's schema as it registers; they always are, and Quench skips the check while the fixers aren't built.
- **Chunk palettes' locks:** every 16-block section of every loaded chunk keeps palettes, on the client and again on the integrated server, and each palette has a threading check with a Semaphore and a ReentrantLock of its own: 112 bytes, 137,000 times at a view distance of 12. Quench's check keeps one field instead. It still catches two threads changing a palette at once and fails both with vanilla's report, and taking and releasing a free palette is one compare-and-set each.
- **Unifont:** the fallback font for any character the other fonts lack has 136,000 glyphs. Vanilla keeps each as two records and an array, 96 bytes for 32 bytes of pixels, 12 MB in all, though a game draws a few hundred of them. Quench packs every glyph's rows into one array, 5 MB, and makes a glyph only when a font looks it up. A glyph is packed only if each of its rows reads back exactly as vanilla's did.

Measured on the same machine as the benchmarks, 2026-11-13, medians. The previous version of Quench and this one took turns with vanilla and Fabric, 5 warm runs each to the title screen and 4 runs of 30 s in the [benchmark world](#in-game-benchmark):

| | Previous version | This version | Vanilla | Fabric 0.20.1 |
| --- | --- | --- | --- | --- |
| Client to the title screen | 4.90 s | 4.64 s | 8.41 s | 8.88 s |
| Live heap at the title screen | 203.9 MB | 153.4 MB | 235.1 MB | 231.8 MB |
| Live heap after playing | 435.2 MB | 370.7 MB | 465.5 MB | 460.8 MB |

In the world that's 64.5 MB less: about 39 MB from the data fixers (their own objects and the maps and arrays holding them), 14 MB from the palettes' checks, and 7 MB from unifont, after its packed arrays. The client also reaches the title screen 0.26 s sooner, the time vanilla spends building the data fixers on the main thread. After playing, Quench holds 19.6% less than Fabric in this session, and 20.1% less in the in-game benchmark's session (369.4 MB to 462.5 MB): about the spec's target of 20%.

| System property | What it does |
| --- | --- |
| `-Dquench.lazyDataFixers=false` | Builds the data fixers as the game starts, as vanilla does |
| `-Dquench.lightLocks=false` | Gives every chunk palette vanilla's two lock objects |
| `-Dquench.compactGlyphs=false` | Keeps unifont's glyphs as vanilla does |

## How Quench boots the game

1. `sh.pustka.quench.launch.QuenchClient` and `QuenchServer` replace vanilla's client and server main classes.
2. They find the mods and check their dependencies, then load Minecraft and the mods through Quench's own class loader, so each game class can be changed as it loads.
3. Changes are made with the JDK's built-in Class-File API, not Mixin or ASM. Each one is logged, and one whose target code has moved logs a warning instead of crashing the game.
4. They then call Minecraft's own `main` method.

### Mod discovery index

Finding mods reads only each jar's `quench.mod.json`, never the rest of the jar. Quench keeps what it read in `.quench/cache/mod-index.json` inside the game directory: for each jar in the mods folder, its size, its modification time, and its `quench.mod.json` or a note that it had none.
- **Warm launches:** a jar whose size and modification time still match isn't opened. Its `quench.mod.json` comes from the index and is checked again like a freshly read one, so a broken mod is still reported every launch.
- **New and changed jars:** these are read, in parallel when there are six or more, and the index is rewritten in one step. Jars that are gone are dropped from it.
- **Rebuilding:** the index is only a cache. One that's missing, unreadable or from another version of Quench is rebuilt.

Measured on the same machine as the benchmarks, timing discovery alone in a fresh JVM, 6 runs each:

| Mods folder | Before the index | First launch | Later launches |
| --- | --- | --- | --- |
| The example mod's jar | 4.3 ms | 8.5 ms | 5.4 ms |
| 200 jars of 1.5 MB | 56 ms | 30 ms | 13.5 ms |

The launch right after the index is written is a little slower than later ones: 6.4 ms and 19 ms. With a single mod, the difference doesn't show in a real launch. The client found the example mod in 6–7 ms with the index or without it, and in 10 ms on the launch that wrote it.

| System property | What it does |
| --- | --- |
| `-Dquench.modIndex=false` | Reads every jar every launch, and neither reads nor writes the index |

### Transform cache

Every class Quench's class loader defines is cached between launches in `.quench/cache/transform/` inside the game directory, as the loader defines it before Mixin: patched by Quench, or as it is in its jar. A warm launch defines each class straight from the cache. It doesn't look for the class in the jars, inflate it from a compressed jar, or patch it again. Mixin still applies Mixins to every class, every launch.
- **Also cached:** the classes Mixin reads without defining them, such as the mods' Mixin classes, so Mixin gets them from the cache too. Classes none of the loader's jars have are noted as well, so a library class isn't looked for in every mod jar again.
- **Cache key:** a hash of the Java version, the game, loader and mod jars, and every patch. Jars are fingerprinted by path, size and modification time, so any change starts a fresh cache. Patches go into the key by class, each class's in the order they're applied, so the order the patch list was put together in can't change it.
- **An empty cache shows in the log:** a launch with nothing cached for its key says "Transform cache: none yet". If every launch says so, the key keeps changing, and every launch loads classes as slowly as the first. From the API's first commit until its fix on 2026-11-27, that cost 0.3 s of startup with no mods and 0.7 s with 200; see [Startup with mods](#startup-with-mods).
- **Storage:** each key has one uncompressed file, memory-mapped. Its index is a hash table that lookups read in place, so opening the cache takes 3–5 ms however many classes it holds. Classes are defined straight from the mapping, without copying their bytes onto the heap.
- **Saving:** while the game runs, Quench only notes each new class's name and jar. When the game exits, it reads those classes back from their jars and writes them, with the cached ones, into a new file that's renamed into place in one step, so a crash loses only that session's entries. A launch that found no new classes writes nothing.
- **Damage:** a file whose parts don't add up is ignored and rebuilt, and an entry that points outside its file counts as missing.
- **Cleanup:** only the current key and the one before it are kept.

Jars are also read without checking signatures; see [Minecraft's signed jar](#minecrafts-signed-jar).

Measured on the same machine as the benchmarks, 2026-11-07, client to the title screen, medians. The profiles took turns, 5 warm runs each:

| | No mods | 200 mods |
| --- | --- | --- |
| Before, caching only Quench's patches | 8.07 s | 10.63 s |
| Every class cached | 7.55 s | 9.94 s |
| Process start → Minecraft's `main` | 0.84 → 0.63 s | 1.14 → 0.94 s |
| `main` → resource reload | 4.28 → 4.08 s | 6.48 → 5.87 s |
| CPU time | 26.8 → 24.5 s | 34.5 → 32.6 s |
| Cache file | 6,289 classes, 38 MB | 15,091 classes, 78 MB |
| Saving it at exit: on the first launch, then on one that found 10 new classes | 0.4 s, then 50 ms | 0.85 s, then 100 ms |
| Cold start (`-Pbench.cold=true`), 3 runs | 8.41 → 8.27 s | 10.82 → 10.71 s |

The live heap didn't change. With the cache turned off, that version started no faster than the one before it (8.19 s and 10.64 s): the signature check it no longer ran for classes still ran for Minecraft's `version.json`, just after `main`. So the whole warm gain was the cache's. Launches with `-Dquench.transformCache.verify=true` read and patch every class anyway; with and without mods, they found every cached class identical to a fresh read.

| System property | What it does |
| --- | --- |
| `-Dquench.transformCache=false` | Turns the cache off |
| `-Dquench.transformCache.fullHash=true` | Fingerprints jars by SHA-256 instead of size and modification time |
| `-Dquench.transformCache.verify=true` | Reads and patches every class anyway, and logs any cached class that differs |

### Minecraft's signed jar

Mojang signs Minecraft's jar. Quench defines classes without signers, so it reads the jar without checking signatures too, through one handle per jar opened without the check. That covers classes, Minecraft's own files such as `version.json`, and each mod's Mixin config. Files are still looked up in the usual order, the parent class loader first; only how they're read changes.

Read the usual way, through a `jar:` URL, the first file taken from a signed jar sets up the check: 116–175 ms on the main thread. The check then keeps the jar's parsed manifest for as long as the game runs, an entry for each of the 32,876 files Mojang signed.

Measured on the same machine as the benchmarks, 2026-11-08, client to the title screen, medians. This version and the one before it took turns, 5 warm runs each; before, Minecraft's read of its `version.json` still set up the check:

| | No mods | 200 mods |
| --- | --- | --- |
| Warm start | 7.44 → 7.24 s | 9.50 → 9.31 s |
| Live heap | 232.4 → 213.4 MB | 301.3 → 281.1 MB |

### Fast startup

Some of vanilla's own startup work runs on the main thread without needing to. Quench moves it or does it once, and vanilla's results stay the same:
- **Native libraries:** the client loads its native libraries (LWJGL, SDL, OpenAL, shaderc and others, each one unpacked and checked against its jar) on a thread of their own while the main thread bootstraps the game, which needs none of them. The main thread waits for them just before `ClientBootstrap`, the first code that does. Vanilla already loads them in a shuffled order, so none of them depends on what loads alongside it.
- **Crash report warm-up:** as it starts, vanilla reserves memory for a crash and builds a throwaway crash report, which gathers details about the system. Client and server now do that on a thread of its own; on the client it waits for the native libraries, which set up the folder JNA unpacks itself into.
- **Block state caches:** every block state's cache checks which of its faces can hold up things placed on them, and most of those checks repeat, because thousands of states share the same shapes. While vanilla builds the caches, each check of a pair of shapes is made once and reused: 53,178 made and 373,110 reused. A check depends on nothing but the two shapes, which never change, so the answer can't differ; `-Dquench.fastStartup.verify=true` compares every reused answer with a fresh check anyway.
- **Loading screen:** once loading finishes, vanilla keeps the Mojang logo up for a second, then fades it out over another. By default Quench starts the fade at once and makes it 0.3 s long.

Measured on the same machine as the benchmarks, 2026-11-09, medians. This version and the one before took turns, 5 warm runs each:

| | Before | After |
| --- | --- | --- |
| Client to the title screen, no mods | 7.84 s | 5.08 s |
| The same, with vanilla's loading screen | 7.84 s | 6.78 s |
| Client to the title screen, 200 mods | 10.34 s | 7.52 s |
| Dedicated server to "Done" | 4.69 s | 3.82 s |

The client now reaches the resource reload 1.1–1.2 s sooner, and the loading screen leaves 0.3 s after loading finishes instead of 2 s. CPU time fell by 1.6 s, and the live heap didn't change.

Three costs are left as they are:
- **Vulkan check:** vanilla checks whether Vulkan works, about 0.3 s, even though it then runs on OpenGL. The result goes only into crash reports and Mojang's telemetry, so skipping it would report something untrue.
- **Display modes:** every monitor's fullscreen modes are listed as the window opens, about 0.1 s.
- **The rest of the block state caches:** they're built inside the `Blocks` class's static initializer, where spreading the work across threads risks a deadlock.

| System property | What it does |
| --- | --- |
| `-Dquench.loadingScreen=short` | The default: the logo fades out as soon as loading finishes, over 0.3 s |
| `-Dquench.loadingScreen=instant` | No fade: the title screen appears as soon as loading finishes |
| `-Dquench.loadingScreen=vanilla` | Vanilla's loading screen: the logo stays a second, then fades over another |
| `-Dquench.fastStartup=false` | Loads native libraries, warms up crash reports and makes support checks as vanilla does |
| `-Dquench.fastStartup.verify=true` | Compares every reused support check with a fresh one, and logs how many were made and reused |

### Atlas cache

Building a texture atlas means listing its sprites, reading and decoding every PNG and its metadata, then stitching them together and making mipmaps. The first part gives the same answer every launch until a resource pack or mod changes, so the client keeps it in `.quench/cache/atlases/` inside the game directory: each sprite's decoded pixels and metadata, about 8 MB for vanilla's 12 atlases.
- **Warm launches:** each atlas's sprites come from the cache, built a batch at a time across the loading threads. Then vanilla's own code stitches them, makes their mipmaps and uploads them, exactly as for freshly decoded sprites.
- **Identical output:** the same sprites through the same code give the same atlas. `-Dquench.atlasCache.verify=true` checks this by also building each atlas vanilla's way and comparing every sprite at every mip level; on vanilla's assets, all 12 atlases match pixel for pixel.
- **Cache key:** the game version, the mods, the atlas, and a fingerprint of every resource pack in order. Zip packs and mod jars count by path, size and modification time, folder packs by every file's, and vanilla's own by the game jar. Any change rebuilds the atlas, and a pack of a kind Quench can't fingerprint leaves it uncached.
- **Cleanup:** each atlas keeps its current entry and the one before.

Measured on the same machine as the benchmarks, 5 launches each, through `:bench`'s harness:

| | Cache off | Cache on |
| --- | --- | --- |
| Resource reload, vanilla's assets | 1.26 s | 1.09 s |
| Resource reload, with 4,000 extra block textures | 1.43 s | 1.31 s |
| Atlas loading CPU time, vanilla's assets | 2.1–2.8 s | 1.0–1.3 s |

The gain is small because vanilla already decodes sprites across every core, alongside model loading. What's left is model baking, shader compiling and, on the render thread, uploading the atlases. Minecraft 26.3 composes each atlas on the GPU, from a texture per sprite, and that took 130 ms for vanilla's atlases and 280 ms with the extra textures. Baked models and compiled shaders are cached now ([Model cache](#model-cache), [Shader cache](#shader-cache)). Uploading cached atlases directly is still to do.

| System property | What it does |
| --- | --- |
| `-Dquench.atlasCache=false` | Turns the atlas cache off and patches none of it in |
| `-Dquench.atlasCache.verify=true` | Builds every atlas both ways and logs whether they match |

### Model cache

Loading models means reading every block model's JSON, working out which models need which, grouping block states that look alike, and baking each model into quads. Most of that gives the same answer every launch until a resource pack or mod changes, so the client keeps it in `.quench/cache/models/` inside the game directory, about 9 MB for vanilla's models:
- **Parsed block models:** all 4,194 of them, so the JSON files aren't opened or parsed again.
- **Baked geometry:** the quads of each block model in each rotation, and of each layer of each generated item model, keyed the way vanilla keys and shares its own bakes.
- **Block groups:** which block states look alike, which tells the game what to redraw when a block changes.

How it's used and checked:
- **Warm launches:** vanilla's own code still reads the blockstate and item definitions, works out which models they need, and puts every block and item model together, with the cached parts in place of parsing and baking. Models of other kinds, such as a mod's own, are made as usual.
- **Identical output:** cached models are rebuilt with vanilla's constructors, in vanilla's order, sharing what vanilla shares. `-Dquench.modelCache.verify=true` builds everything both ways and compares. On vanilla's assets, all 4,194 parsed models, the groups of all 35,725 block states, 7,928 block geometries and 1,052 item layers match.
- **The one exception:** vanilla bakes a generated item's side faces in a different order every launch, because it collects them in a hash set. Those are compared as the same quads in any order.
- **Cache key:** the game version, the mods, the mipmap level, and the same pack fingerprints as the atlas cache.
- **Sprites:** cached geometry is only used if every sprite it uses is at the same place in its atlas. Geometry that uses the missing texture isn't cached, so vanilla still reports missing textures every launch.
- **Cleanup:** the current entry and the one before are kept.

Measured on the same machine through `:bench`'s harness with the example mod, 4 launches each, medians:

| | Cache off | Cache on |
| --- | --- | --- |
| Model loading CPU time, 3 worker threads | 1.29 s | 0.83 s |
| Resource reload, 3 worker threads | 1.39 s | 1.30 s |
| Resource reload, 15 worker threads | 1.25 s | 1.21 s |

With 15 worker threads, models were the last part of the reload to be ready: about 0.75 s in, when the shaders were done at 0.54 s. With the cache, they're ready at about 0.64 s. `-Dmax.bg.threads=3` stands in for a machine with fewer cores, where the reload is short of CPU rather than waiting on one chain. Most of the model loading left is parsing the blockstate and item definitions, which the cache doesn't cover yet, and putting models together from the cached parts.

| System property | What it does |
| --- | --- |
| `-Dquench.modelCache=false` | Turns the model cache off and patches none of it in |
| `-Dquench.modelCache.verify=true` | Builds every model both ways and logs whether they match |

### Shader cache

Minecraft 26.3 compiles each of its 192 render pipelines in three steps on the loading threads, then the driver compiles and links the result on the render thread:

| Step | CPU time, 3 worker threads |
| --- | --- |
| GLSL to SPIR-V, with shaderc | 0.70 s |
| Reflecting on the SPIR-V to bind vertex attributes and uniforms | 0.11 s |
| SPIR-V back to GLSL for OpenGL, with SPIRV-Cross | 0.33 s |
| The driver's compile and link, on the render thread | 0.07–0.12 s |

The first three give the same answer every launch until a resource pack, a mod, the game or the graphics device changes. So the client keeps what they give in `.quench/cache/shaders/` inside the game directory: each pipeline's SPIR-V, its bindings and its GLSL, about 5 MB for vanilla's.

How it's used and checked:
- **Warm launches:** a pipeline's compile result is built from the cache, and the OpenGL backend gets the cached GLSL instead of decompiling. The driver still compiles and links each program as before; NVIDIA's driver keeps its own cache of that.
- **Vulkan:** the SPIR-V is kept too, so the Vulkan backend can use the cache.
- **Identical output:** `-Dquench.shaderCache.verify=true` compiles every pipeline both ways and compares. On vanilla's shaders, all 192 pipelines' SPIR-V, bindings and GLSL match, byte for byte.
- **Cache key:** the game version, the mods, the same pack fingerprints as the other caches, the graphics backend, GPU, driver and device features, and whether RenderDoc is attached.
- **Fingerprints:** each pipeline's entry also carries a fingerprint of the pipeline's definition and its shaders' sources, so a pipeline that changed is compiled afresh. Vanilla lists a pipeline's uniforms in a different order every launch, so the fingerprint sorts them.
- **Scope:** only pipelines compiled from a reload's own shader sources use the cache. The few the loading screen compiles before the first reload, and post effects compiled later, are compiled as usual.
- **Cleanup:** the current entry and the one before are kept.

Measured on the same machine through `:bench`'s harness with the example mod and the model cache on, 4 launches each, medians:

| | Cache off | Cache on |
| --- | --- | --- |
| Shader loading CPU time, 3 worker threads | 1.26 s | 0.14 s |
| Resource reload, 3 worker threads | 1.28 s | 1.08 s |
| Resource reload, 15 worker threads | 1.15 s | 0.98 s |
| Title screen, 15 worker threads | 8.57 s | 8.37 s |

With both caches, the shaders are again the last part of the reload to be ready, at about 0.6 s. That's no longer compiling: the render thread runs the driver's compiles between drawing loading-screen frames. Saving the driver's program binaries would cut those 0.07–0.12 s of compiling, but not the waiting between frames, so it isn't done.

| System property | What it does |
| --- | --- |
| `-Dquench.shaderCache=false` | Turns the shader cache off and patches none of it in |
| `-Dquench.shaderCache.verify=true` | Compiles every pipeline both ways and logs whether they match |

Today Quench makes these changes:
- It makes 15 of Minecraft's classes, such as `BlockState` and `ServerLevel`, implement Quench's API types. That's all it does to them.
- It fires Quench's events from the server's lifecycle and ticks, worlds' ticks, players joining and leaving, block breaking and use, item use, deaths, the client's ticks, its changes of world, and changes to its world's sections.
- It registers mods' content files just before the built-in registries freeze, and puts their items in the creative menu's tabs.
- It fires the HUD, status bar, world overlay and tooltip events on the client, draws mods' tooltip images, and adds mods' key bindings to its options.
- It registers its own content and runs `main` entrypoints just before the built-in registries freeze.
- It runs the side's entrypoints after Minecraft's bootstrap.
- It converts each chunk as it loads, for Anneal's block placeholders.
- It skips vanilla's data fixer check for mods' entity types.
- It reads saved item stacks through Anneal, for its item placeholders.
- It lets Anneal swap a saved entity's data before the entity is created, for its entity placeholders.
- It checks a world's mod list before the world loads, for Anneal's backups.
- It adds Quench's own commands, such as `/quench leftovers` and `/quench profile`.
- It finds mods' message types by id in Minecraft's payload codec, and hands their messages to each side's handler.
- It loads mods' assets and data as built-in packs.
- It lets the atlas cache record each sprite as it's made, and build atlases from its cache.
- It lets the model cache answer block model parsing, block grouping and geometry baking, and save what the game made.
- It lets the shader cache answer pipeline compiling and GLSL decompiling, and save what the game compiled.
- It works out which mod each crash report points at, and names it at the top of the report.
- It shows Quench's crash window as the client exits from a crash.
- It reports the client brand as `quench`.
- It reports the server brand as `quench`.
- It adds its version to the window title.
- It adds a line to the title screen, with the number of mods loaded.

## Legal

Quench never redistributes Minecraft. Tongs downloads the game from Mojang on your machine, and so does the installer for a server. Quench is not affiliated with Mojang or Microsoft.

The installer carries copies of Mixin (MIT, its license inside its jar) and ASM (3-clause BSD, in the installer's `META-INF/licenses`), which it copies into the folders it installs into.

Quench, Tongs and the rest of this repository are under the [Apache License 2.0](LICENSE), except for the template and the two ports below. [`template/`](template) is under [CC0 1.0](template/LICENSE), so a mod made from it can take any license. [pustka-sh/quench-benchmarks](https://github.com/pustka-sh/quench-benchmarks) is under the MIT License.

[`mods/appleskin`](mods/appleskin) is ported from [AppleSkin](https://github.com/squeek502/AppleSkin) by squeek502, which is released into the public domain under the Unlicense. Its license is kept beside it, in [`mods/appleskin/LICENSE`](mods/appleskin/LICENSE).

[`mods/lightoverlay`](mods/lightoverlay) is ported from [Light Overlay](https://github.com/shedaniel/LightOverlay) by shedaniel, which is under the Apache License 2.0. That license is kept beside it, in [`mods/lightoverlay/LICENSE`](mods/lightoverlay/LICENSE). Each file the port changed says so at its top, and the port's [README](mods/lightoverlay/README.md) lists the rest of its changes.
