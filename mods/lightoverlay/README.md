# Light Overlay on Quench

This is [Light Overlay](https://github.com/shedaniel/LightOverlay) by shedaniel, ported to Quench's API from its Fabric version for Minecraft 1.21.6 (12.0.0, commit 1eb139b). That is the newest version upstream has. It's under the Apache License 2.0, in [`LICENSE`](LICENSE).

## What the port changed

- **Java:** each file from upstream says at its top how it was changed. [`LightOverlayQuench`](src/main/java/me/shedaniel/lightoverlay/quench/LightOverlayQuench.java) is new: it takes the place of upstream's Fabric glue.
- **Language files:** each gains `key.category.lightoverlay.category`, with the same text as upstream's `key.lightoverlay.category`. That is the name Quench's key bindings give the key's category.
- **Left out:**
  - the Forge and NeoForge versions, and the build that merges them;
  - the settings screen through Cloth Config, and its Mod Menu entry;
  - the lines on the F3 screen;
  - the icon, which Quench's mod metadata has no place for.

See the README's [Light Overlay](../../README.md#light-overlay) section for how it runs on Quench.
