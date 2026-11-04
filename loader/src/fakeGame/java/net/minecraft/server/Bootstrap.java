package net.minecraft.server;

/** Like vanilla's: returns early once bootstrapped, which Quench's hook must survive. */
public class Bootstrap {
    private static volatile boolean isBootstrapped;

    public static void bootStrap() {
        if (isBootstrapped) {
            return;
        }
        isBootstrapped = true;
        System.setProperty("fake.bootstrap.ran", "true");
    }
}
