# Porting a Fabric mod to Quench

Quench doesn't load Fabric mods, but a Fabric mod for Minecraft 26.x often ports in an afternoon. Both loaders use the same Mixin (Fabric's fork), and on 26.x neither needs remapping, since Minecraft ships unobfuscated. What decides how much work a port is: **how much of Fabric API the mod uses.** Quench has no equivalent of Fabric API yet, only entrypoints, so mods register content through vanilla's registries directly.

This guide covers Quench 0.1.0-alpha.1 on Minecraft 26.3.

## Will it port?

| The mod uses | On Quench |
| --- | --- |
| Entrypoints (`ModInitializer`, `ClientModInitializer`, `DedicatedServerModInitializer`) | Same three, in `sh.pustka.quench.api` |
| Mixins: `@Inject`, `@Redirect`, `@ModifyArg`, `@Overwrite`, accessors and invokers | Same Mixin, same config format, no refmaps |
| Blocks, items and entities through `Registry.register` and `BuiltInRegistries` | Works as is, from the `main` entrypoint |
| `assets/` and `data/` in the jar | Load as a built-in pack per mod, as with Fabric's resource loader |
| Fabric API events (`ServerTickEvents`, `UseBlockCallback`, …) | Quench's own events, on `main` and in the next release; see [Events](#events). Ones Quench doesn't have yet need a Mixin into the vanilla method the event wraps |
| Fabric API registries and helpers (`FabricBlockSettings`, item groups) | Blocks and items as data in a content file, with item group placement and behavior classes, on `main` and in the next release; see the README's [Blocks, items and entities](../README.md#blocks-items-and-entities). Vanilla's registries still work too |
| Fabric API's HUD callback and HUD elements, tooltip callback and tooltip components, and key binding helper | `HudRenderEvent`, `HudBarEvent` for the health and food bars, `ItemTooltipEvent` with lines and images, and `QKeyBinding`, on `main` and in the next release; see [Events](#events) |
| Fabric API networking (`PayloadTypeRegistry`, `ServerPlayNetworking`, `ClientPlayNetworking`) | `MessageType`, declared with a writer and a reader instead of a payload codec, then `send`, `sendToServer`, `onClient` and `onServer`, on `main` and in the next release; see the README's [Messages](../README.md#messages) |
| Fabric API's other rendering APIs | **No equivalent yet.** Use vanilla's own classes or a Mixin |
| Fabric's `FabricLoader.getInstance()` (config dir, mod list, environment) | `sh.pustka.quench.api.Quench`: `configDir()`, `mods()`, `isLoaded(id)`, `side()`, on `main` and in the next release |
| Access wideners | Not supported. Use Mixin accessors and invokers |
| MixinExtras (`@WrapOperation`, `@ModifyExpressionValue`, …) | Not bundled with Quench, unlike Fabric Loader. Rewrite those injectors with plain Mixin |
| Jar-in-jar dependencies | Not supported. Shade small libraries |

So a mod that is mostly Mixins plus vanilla registration ports almost line for line. A mod built on Fabric API's events, networking or HUD hooks moves those parts to Quench's own API, on `main` and in the next release, or into Mixins where the API has nothing yet.

## Steps

### 1. Start from the template

Copy [`template/`](../template) and move your sources into it. It builds with Tongs, Quench's Gradle plugin, instead of Fabric Loom, and gets Quench and Tongs from [maven.pustka.sh](https://maven.pustka.sh):

```kotlin
plugins {
    id("sh.pustka.tongs") version "0.1.0-alpha.1"
}

repositories {
    maven("https://maven.pustka.sh/releases")
}

tongs {
    minecraftVersion = "26.3"
}

dependencies {
    quench("sh.pustka.quench:quench:0.1.0-alpha.1")
}
```

Drop Loom's `mappings`, `modImplementation` and the Fabric API dependency. Tongs puts Minecraft and its libraries on the classpath itself.

### 2. Replace `fabric.mod.json` with `quench.mod.json`

```json
{
  "schema": 1,
  "id": "examplemod",
  "version": "${version}",
  "name": "Example Mod",
  "environment": "*",
  "entrypoints": {
    "main": ["com.example.examplemod.ExampleMod"],
    "client": ["com.example.examplemod.ExampleClient"]
  },
  "mixins": ["examplemod.mixins.json"],
  "depends": {
    "quench": "0.1.x",
    "minecraft": "26.3.x"
  }
}
```

| `fabric.mod.json` | `quench.mod.json` |
| --- | --- |
| `schemaVersion` | `schema` (always `1`) |
| `id`, `version`, `name` | Same. `id` is 2–64 lowercase letters, digits, `-` or `_`, starting with a letter |
| `environment` | Same values: `*`, `client`, `server` |
| `entrypoints.main` / `client` / `server` | Same names |
| `mixins` | Same: a list of config file names |
| `depends` / `breaks` | Same idea. Built in: `minecraft`, `quench`, `java`. Drop `fabricloader` and `fabric-api` |
| `description`, `authors`, `contact`, `icon`, `license`, `accessWidener`, `jars`, `custom`, `suggests` | **Leave them out.** Quench rejects fields it doesn't know, and says which one |

With Tongs you can leave `entrypoints` out: it adds every class that implements one of the initializer interfaces as it builds the mod, and checks the file and your Mixin configs at build time.

### 3. Swap the entrypoint interfaces

```java
// Before
import net.fabricmc.api.ModInitializer;
// After
import sh.pustka.quench.api.ModInitializer;

public final class ExampleMod implements ModInitializer {
    @Override
    public void onInitialize() {
        // register blocks, items, entities here
    }
}
```

Do the same for `ClientModInitializer` and `DedicatedServerModInitializer`. `main` entrypoints run during Minecraft's bootstrap, after vanilla's content is registered and before the registries freeze. Client and server entrypoints run once the bootstrap has finished.

### 4. Keep your Mixins

Mixin configs and Mixin classes stay as they are. On 26.x there are no refmaps to generate, and Mixins target Minecraft's real names. Classes listed under `client` or `server` apply only on that side.

### 5. Replace Fabric API calls

The most common replacements:
- **Registering content:** a content file, on `main` and in the next release, or `Registry.register(BuiltInRegistries.BLOCK, key, block)` with a `ResourceKey` from your `main` entrypoint. See [Blocks, items and entities](../README.md#blocks-items-and-entities).
- **Events:** use Quench's, below, or find the vanilla method the Fabric event wraps and `@Inject` into it.
- **Item group entries:** for blocks and items in a content file, its `tab` and `after`; for ones registered in code, a Mixin into the creative tab's display items builder.

For whole mods ported this way, see the README's [AppleSkin](../README.md#appleskin) and [Light Overlay](../README.md#light-overlay):
- AppleSkin's Mixins became `HudBarEvent`, `ClientTickEvent` and `ItemTooltipEvent` listeners, and its network payloads `MessageType`s.
- Light Overlay's thread pool became Quench's workers reading snapshots, and its packet Mixin `ClientSectionChangeEvent`.

Both run on Quench's API alone.

### Events

Quench's events are on `main`, and come with the release after 0.1.0-alpha.1. A Fabric callback registered in code becomes a static method marked `@Listen`, which Tongs finds as the mod builds:

```java
// Before
ServerTickEvents.END_SERVER_TICK.register(server -> ticks++);
// After
@Listen
static void onTick(ServerTickEvent.End event) {
    ticks++;
}
```

| Fabric API | Quench |
| --- | --- |
| `ServerLifecycleEvents.SERVER_STARTING`, `SERVER_STARTED`, `SERVER_STOPPING`, `SERVER_STOPPED` | `ServerStartingEvent`, `ServerStartedEvent`, `ServerStoppingEvent`, `ServerStoppedEvent` |
| `ServerTickEvents.START_SERVER_TICK`, `END_SERVER_TICK` | `ServerTickEvent.Start`, `.End` |
| `ServerTickEvents.START_WORLD_TICK`, `END_WORLD_TICK` | `WorldTickEvent.Start`, `.End` |
| `ServerPlayConnectionEvents.JOIN`, `DISCONNECT` | `PlayerJoinEvent`, `PlayerLeaveEvent` |
| `PlayerBlockBreakEvents.BEFORE`, `AFTER` | `BlockBreakEvent` (cancel instead of returning false), `BlockBrokenEvent` |
| `UseBlockCallback`, `UseItemCallback` | `BlockUseEvent`, `ItemUseEvent` (cancel instead of returning `FAIL`); they fire on the server only |
| `ServerLivingEntityEvents.AFTER_DEATH` | `EntityDeathEvent`, which fires just before the loot drops |
| `ClientTickEvents.START_CLIENT_TICK`, `END_CLIENT_TICK` | `ClientTickEvent.Start`, `.End` |
| `ClientWorldEvents.AFTER_CLIENT_WORLD_CHANGE` | `ClientWorldLeaveEvent`, then `ClientWorldJoinEvent` |
| `HudRenderCallback`, or a HUD element after vanilla's | `HudRenderEvent`, drawing on its `HudCanvas` |
| `ItemTooltipCallback` | `ItemTooltipEvent` |
| `KeyBindingHelper.registerKeyBinding` | `QKeyBinding.register`, from a client entrypoint; check `wasPressed()` each client tick |
| Debug lines and boxes drawn in the world | `WorldOverlayEvent`, drawing on its `WorldOverlay` |

Events hand over Quench's API types, such as `QPlayer` and `QBlockState`, which are Minecraft's own objects. A version-locked mod can cast them to Minecraft's classes; a mod that uses only the API keeps working across Minecraft releases.

### 6. Run it

```bash
./gradlew runClient
./gradlew reload --continuous   # in another terminal: hot-reloads changes into the running game
```

## Something missing?

What real mods need first decides what goes into Quench's API, so [open an issue](https://github.com/pustka-sh/Quench/issues/new/choose) with the Fabric API calls your mod couldn't do without, even if the port worked another way.
