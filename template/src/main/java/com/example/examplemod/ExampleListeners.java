package com.example.examplemod;

import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.event.Listen;
import sh.pustka.quench.api.event.player.PlayerJoinEvent;

/**
 * The mod's event listeners: static methods marked {@code @Listen}, each taking the event it listens
 * to. There's nothing to register: Tongs finds them as the mod builds and lists them in the built
 * quench.mod.json.
 */
public final class ExampleListeners {
    private ExampleListeners() {
    }

    /** Runs on the server, singleplayer's included, once a player is in the world. */
    @Listen
    static void onPlayerJoin(PlayerJoinEvent event) {
        QPlayer player = event.player();
        player.sendMessage("Welcome, " + player.name() + "! Example Mod's block is in the Building Blocks tab.");
    }
}
