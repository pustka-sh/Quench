package com.example.examplemod;

import net.minecraft.SharedConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sh.pustka.quench.api.ModInitializer;

/** Runs on both the client and the server, as Minecraft starts. quench.mod.json lists it as the main entrypoint. */
public final class ExampleMod implements ModInitializer {
    public static final Logger LOGGER = LoggerFactory.getLogger("Example Mod");

    @Override
    public void onInitialize() {
        // Minecraft 26.x is unobfuscated, so mods use vanilla's classes by their real names
        LOGGER.info("Hello from Example Mod on Minecraft {}!", SharedConstants.getCurrentVersion().name());
    }

    /** What the title screen Mixin logs. Change it while the game runs, then run ./gradlew reload. */
    public static String greeting() {
        return "Example Mod says hello from the title screen";
    }
}
