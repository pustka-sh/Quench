package com.example.fakemod;

import sh.pustka.quench.api.ModInitializer;

/** Records that it ran, and in which class loader, for the tests to check. */
public class FakeMod implements ModInitializer {
    @Override
    public void onInitialize() {
        System.setProperty("fake.mod.main", FakeMod.class.getClassLoader().getName());
        // Main entrypoints run after the bootstrap, so its work must already be done
        System.setProperty("fake.mod.sawBootstrap", String.valueOf(Boolean.getBoolean("fake.bootstrap.ran")));
    }
}
