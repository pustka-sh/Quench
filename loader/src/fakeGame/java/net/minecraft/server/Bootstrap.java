package net.minecraft.server;

import net.minecraft.core.registries.BuiltInRegistries;

/** Like vanilla's: returns early once bootstrapped, which Quench's hook must survive. */
public class Bootstrap {
    private static volatile boolean isBootstrapped;

    public static void bootStrap() {
        if (isBootstrapped) {
            return;
        }
        isBootstrapped = true;
        BuiltInRegistries.bootStrap();
        System.setProperty("fake.bootstrap.ran", "true");
    }
}
