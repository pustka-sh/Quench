package com.example;

import sh.pustka.quench.api.ClientModInitializer;
import sh.pustka.quench.api.client.QKeyBinding;

/** Runs only on the client, after every mod's main entrypoint. */
public final class ExampleClient implements ClientModInitializer {
    /** G, listed under "Example Mod" in Controls; it shows or hides the mod's HUD line. */
    public static QKeyBinding toggleHud;

    @Override
    public void onInitializeClient() {
        toggleHud = QKeyBinding.register("key.examplemod.toggle_hud", 71, "examplemod:example");
        ExampleMessages.registerClient();
        ExampleMod.LOGGER.info("Example Mod's client side is ready");
    }
}
