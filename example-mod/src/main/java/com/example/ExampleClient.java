package com.example;

import sh.pustka.quench.api.ClientModInitializer;

/** Runs only on the client, after every mod's main entrypoint. */
public final class ExampleClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        ExampleMod.LOGGER.info("Example Mod's client side is ready");
    }
}
