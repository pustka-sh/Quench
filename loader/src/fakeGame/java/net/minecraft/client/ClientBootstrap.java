package net.minecraft.client;

/** Like vanilla's, the first code in the client's main that needs the native libraries. */
public class ClientBootstrap {
    public static void bootstrap() {
        System.setProperty("fake.clientBootstrap.librariesLoaded", String.valueOf(Boolean.getBoolean("fake.libraries.loaded")));
    }
}
