package com.example;

import net.minecraft.SharedConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sh.pustka.quench.api.ModInitializer;

/** Runs on both the client and the server, once Minecraft's bootstrap has finished. */
public final class ExampleMod implements ModInitializer {
    public static final Logger LOGGER = LoggerFactory.getLogger("Example Mod");

    @Override
    public void onInitialize() {
        // Vanilla classes are unobfuscated in 26.x, so mods can use them by their real names
        LOGGER.info("Hello from Example Mod on Minecraft {}!", SharedConstants.getCurrentVersion().name());
    }
}
