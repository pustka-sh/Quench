package com.example;

import net.minecraft.SharedConstants;

/**
 * Stand-in until the Quench loader can call mod entrypoints. It compiles against vanilla
 * class names directly, which works because 26.x ships unobfuscated.
 */
public final class ExampleMod {
    private ExampleMod() {
    }

    public static String minecraftVersion() {
        return SharedConstants.getCurrentVersion().name();
    }
}
