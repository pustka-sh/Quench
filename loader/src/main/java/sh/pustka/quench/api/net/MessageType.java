package sh.pustka.quench.api.net;

import java.util.function.BiConsumer;
import java.util.function.Consumer;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.impl.net.Messages;

/**
 * A kind of message a mod sends between the server and its players' clients, for what Minecraft
 * doesn't send by itself. A mod declares each kind once, as it starts, with how a message is
 * written and read back, and says what each side does with the ones it gets:
 *
 * <pre>{@code
 * record Saturation(float value) {}
 *
 * static final MessageType<Saturation> SATURATION = MessageType.of(QId.of("mymod", "saturation"),
 *         (message, out) -> out.writeFloat(message.value()),
 *         in -> new Saturation(in.readFloat()));
 *
 * SATURATION.onClient(message -> shown = message.value());        // in the client's entrypoint
 * SATURATION.send(player, new Saturation(player.saturation()));   // on the server
 * }</pre>
 *
 * <ul>
 *   <li><b>Written as it's sent,</b> on the sending thread, so a message holds what was true then.
 *       The other side reads it on its main thread, just before its handler gets it.</li>
 *   <li><b>Only where the mod is:</b> a client or a server without the type drops its messages, as
 *       vanilla ones do, so sending to them costs only the bytes.</li>
 *   <li><b>Sizes:</b> up to 1 MiB from the server, and 32 KiB from a client, as Minecraft allows.</li>
 *   <li><b>Failures:</b> if reading a message or its handler throws, the error is logged naming the
 *       mod and the message is dropped. A player's message never stops the server.</li>
 * </ul>
 *
 * @param <M> what a message holds
 */
public interface MessageType<M> {
    /**
     * Declares a kind of message. Declare each as the mod starts, such as in a static field its
     * entrypoint uses, so it's known before one arrives.
     *
     * @throws IllegalArgumentException if another type has the id, or it's in the {@code minecraft} namespace
     */
    static <M> MessageType<M> of(QId id, Writer<M> writer, Reader<M> reader) {
        return Messages.declare(id, writer, reader);
    }

    QId id();

    /**
     * Sends a message to the player's client. On the server, from any thread; a player who has left
     * gets nothing.
     *
     * @throws IllegalArgumentException if the player is the client's own, not the server's, or the
     *                                  message comes to more than 1 MiB
     */
    void send(QPlayer player, M message);

    /**
     * Sends a message to the server the client plays on. From any thread; outside a world it's dropped.
     *
     * @throws IllegalArgumentException if the message comes to more than 32 KiB
     * @throws IllegalStateException    on a dedicated server, which has no server to send to
     */
    void sendToServer(M message);

    /** What the client does with each of these messages from the server, on its main thread. Setting it again replaces it. */
    void onClient(Consumer<? super M> handler);

    /** What the server does with each of these messages from a player's client, on the server thread. Setting it again replaces it. */
    void onServer(BiConsumer<? super QPlayer, ? super M> handler);

    /** Writes a message's values, in the order its {@link Reader} reads them back. */
    @FunctionalInterface
    interface Writer<M> {
        void write(M message, MessageOutput out);
    }

    /** Reads a message back, value by value, in the order its {@link Writer} wrote them. */
    @FunctionalInterface
    interface Reader<M> {
        M read(MessageInput in);
    }
}
