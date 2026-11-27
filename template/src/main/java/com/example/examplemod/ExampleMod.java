package com.example.examplemod;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sh.pustka.quench.api.ModInitializer;
import sh.pustka.quench.api.Quench;

/** Runs on both the client and the server, as Minecraft starts. quench.mod.json lists it as the main entrypoint. */
public final class ExampleMod implements ModInitializer {
    public static final Logger LOGGER = LoggerFactory.getLogger("Example Mod");

    @Override
    public void onInitialize() {
        // The mod's block is registered by now, from examplemod.content.json
        LOGGER.info("Hello from Example Mod on Minecraft {}!", Quench.minecraftVersion());
    }

    /** What the title screen Mixin logs. Change it while the game runs, then run ./gradlew reload. */
    public static String greeting() {
        return "Example Mod says hello from the title screen";
    }
}
