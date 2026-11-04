package com.example.fakemod;

import sh.pustka.quench.api.ClientModInitializer;

public class FakeClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        // Runs after the main entrypoint, which must have set this already
        System.setProperty("fake.mod.client", "after-main=" + (System.getProperty("fake.mod.main") != null));
    }
}
