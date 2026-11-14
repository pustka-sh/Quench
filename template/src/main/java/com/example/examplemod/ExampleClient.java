package com.example.examplemod;

import sh.pustka.quench.api.ClientModInitializer;

/**
 * Runs only on the client. It isn't listed in quench.mod.json: Tongs finds it as the mod builds,
 * since it implements ClientModInitializer, and adds it to the entrypoints.
 */
public final class ExampleClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        ExampleMod.LOGGER.info("Example Mod's client side is ready");
    }
}
