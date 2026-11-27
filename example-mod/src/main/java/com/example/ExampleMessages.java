package com.example;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.net.MessageType;
import sh.pustka.quench.api.world.QPos;

/**
 * Example Mod's messages: the server greets each player who joins with where they are, and the
 * player's client thanks it back. The types are declared as this class loads, which the mod's
 * main entrypoint makes happen, so both sides know them before any message comes.
 */
final class ExampleMessages {
    record Greeting(String text, QPos pos, QId dimension) {
    }

    record Thanks(String text) {
    }

    static final MessageType<Greeting> GREETING = MessageType.of(QId.of("examplemod", "greeting"),
            (message, out) -> out.writeString(message.text()).writePos(message.pos()).writeId(message.dimension()),
            in -> new Greeting(in.readString(), in.readPos(), in.readId()));

    static final MessageType<Thanks> THANKS = MessageType.of(QId.of("examplemod", "thanks"),
            (message, out) -> out.writeString(message.text()),
            in -> new Thanks(in.readString()));

    private ExampleMessages() {
    }

    /** From the main entrypoint: what the server does with a player's thanks. */
    static void register() {
        THANKS.onServer((player, thanks) -> ExampleMod.LOGGER.info("Example Mod's server got a message from {}'s client: \"{}\"",
                player.name(), thanks.text()));
    }

    /** From the client entrypoint: what the client does with the server's greeting. */
    static void registerClient() {
        GREETING.onClient(greeting -> {
            ExampleMod.LOGGER.info("Example Mod's client got a message from the server: \"{}\", at ({}, {}, {}) in {}", greeting.text(),
                    greeting.pos().x(), greeting.pos().y(), greeting.pos().z(), greeting.dimension());
            THANKS.sendToServer(new Thanks("Thanks for the greeting"));
        });
    }

    /** On the server, as a player joins. */
    static void greet(QPlayer player) {
        GREETING.send(player, new Greeting("Welcome, " + player.name(), player.blockPos(), player.world().dimension()));
    }
}
