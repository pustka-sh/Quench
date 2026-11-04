package com.example.fakemod;

import sh.pustka.quench.api.ModInitializer;

/** An entrypoint that fails, to check the error names its mod. Not listed in quench.mod.json. */
public class CrashingMod implements ModInitializer {
    @Override
    public void onInitialize() {
        throw new IllegalStateException("boom");
    }
}
