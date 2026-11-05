package com.example.fakemod;

import sh.pustka.quench.api.ModInitializer;

/** Records that it ran, in which class loader, and when, for the tests to check. */
public class FakeMod implements ModInitializer {
    @Override
    public void onInitialize() {
        System.setProperty("fake.mod.main", FakeMod.class.getClassLoader().getName());
        // Main entrypoints run once vanilla's registry contents exist and before they freeze
        System.setProperty("fake.mod.sawContents", String.valueOf(Boolean.getBoolean("fake.registries.created")));
        System.setProperty("fake.mod.beforeFreeze", String.valueOf(!Boolean.getBoolean("fake.registries.frozen")));
    }
}
