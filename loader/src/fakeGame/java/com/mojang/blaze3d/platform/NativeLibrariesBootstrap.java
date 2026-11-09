package com.mojang.blaze3d.platform;

import java.io.IOException;

/** Like vanilla's: loads the native libraries. Here it notes where it ran, and takes a moment. */
public class NativeLibrariesBootstrap {
    public static void loadLibraries() throws IOException {
        System.setProperty("fake.libraries.thread", Thread.currentThread().getName());
        try {
            Thread.sleep(100);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        System.setProperty("fake.libraries.loaded", "true");
    }
}
