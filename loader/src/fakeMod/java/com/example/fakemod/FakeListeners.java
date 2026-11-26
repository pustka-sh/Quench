package com.example.fakemod;

import sh.pustka.quench.api.event.Listen;
import sh.pustka.quench.api.event.server.ServerStartingEvent;

/** A listener, bound from the index in the fake mod's quench.mod.json, as Tongs would write it. */
public final class FakeListeners {
    private FakeListeners() {
    }

    @Listen
    private static void onStarting(ServerStartingEvent event) {
        System.setProperty("fake.mod.listener", FakeListeners.class.getClassLoader().getName());
    }
}
