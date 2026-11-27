package sh.pustka.quench.impl.net;

import java.util.function.BiConsumer;
import java.util.function.Consumer;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.Side;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.net.MessageType;
import sh.pustka.quench.impl.Mods;

/** One of a mod's message types: how its messages are written and read, and each side's handler. */
final class MessageTypeImpl<M> implements MessageType<M> {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");
    /** What reading gives back when it failed, since a reader may give back null for a message that holds nothing. */
    private static final Object UNREADABLE = new Object();

    private final Identifier id;
    private final @Nullable String mod;
    private final Writer<M> writer;
    private final Reader<M> reader;
    private final CustomPacketPayload.Type<MessagePayload> payloadType;
    private final StreamCodec<FriendlyByteBuf, MessagePayload> codec;
    private volatile @Nullable Consumer<? super M> clientHandler;
    private volatile @Nullable BiConsumer<? super QPlayer, ? super M> serverHandler;

    MessageTypeImpl(Identifier id, @Nullable String mod, Writer<M> writer, Reader<M> reader) {
        this.id = id;
        this.mod = mod;
        this.writer = writer;
        this.reader = reader;
        this.payloadType = new CustomPacketPayload.Type<>(id);
        this.codec = StreamCodec.of((buf, payload) -> buf.writeBytes(payload.bytes()), buf -> {
            int length = buf.readableBytes();
            if (length > Messages.MAX_FROM_SERVER) {
                throw new IllegalArgumentException("Payload may not be larger than " + Messages.MAX_FROM_SERVER + " bytes");
            }
            byte[] bytes = new byte[length];
            buf.readBytes(bytes);
            return new MessagePayload(this, bytes);
        });
    }

    @Override
    public QId id() {
        return (QId) (Object) id;
    }

    CustomPacketPayload.Type<MessagePayload> payloadType() {
        return payloadType;
    }

    StreamCodec<FriendlyByteBuf, MessagePayload> codec() {
        return codec;
    }

    /** The mod that declared it, for messages: its name and id, or "a mod" if Quench can't tell. */
    String owner() {
        Mods.LoadedMod info = mod == null ? null : Mods.info(mod);
        return info == null ? "a mod" : info.name() + " (" + mod + ")";
    }

    @Override
    public void send(QPlayer player, M message) {
        if (!((Object) player instanceof ServerPlayer serverPlayer)) {
            throw new IllegalArgumentException("Messages are sent to players on the server, and " + player.name() + " is the client's own");
        }
        MessagePayload payload = payload(message, Messages.MAX_FROM_SERVER, "1 MiB");
        if (serverPlayer.connection != null) {
            serverPlayer.connection.send(new ClientboundCustomPayloadPacket(payload));
        }
    }

    @Override
    public void sendToServer(M message) {
        if (Mods.side() != Side.CLIENT) {
            throw new IllegalStateException("A dedicated server has no server to send " + id + " to");
        }
        ClientMessages.send(payload(message, Messages.MAX_FROM_CLIENT, "32 KiB"));
    }

    MessagePayload payload(M message, int max, String maxText) {
        MessageBuffers.Output out = new MessageBuffers.Output();
        writer.write(message, out);
        byte[] bytes = out.toBytes();
        if (bytes.length > max) {
            throw new IllegalArgumentException("The message " + id + " comes to " + bytes.length + " bytes, more than the " + maxText + " Minecraft allows");
        }
        return new MessagePayload(this, bytes);
    }

    @Override
    public void onClient(Consumer<? super M> handler) {
        clientHandler = handler;
    }

    @Override
    public void onServer(BiConsumer<? super QPlayer, ? super M> handler) {
        serverHandler = handler;
    }

    /** On the client's main thread. A type with no client handler drops its messages. */
    void receivedOnClient(byte[] bytes) {
        Consumer<? super M> handler = clientHandler;
        if (handler == null) {
            return;
        }
        Object message = read(bytes, "the server");
        if (message == UNREADABLE) {
            return;
        }
        try {
            handler.accept(cast(message));
        } catch (RuntimeException | LinkageError e) {
            LOGGER.error("The handler for {}'s message {} from the server failed; the game carries on", owner(), id, e);
        }
    }

    /** On the server thread. Messages over the size a vanilla server takes from a client are dropped. */
    void receivedOnServer(ServerPlayer player, byte[] bytes) {
        BiConsumer<? super QPlayer, ? super M> handler = serverHandler;
        if (handler == null) {
            return;
        }
        String from = player.getGameProfile().name();
        if (bytes.length > Messages.MAX_FROM_CLIENT) {
            LOGGER.warn("{} sent {}'s message {} at {} bytes, over the 32 KiB a client may send; it's dropped", from, owner(), id, bytes.length);
            return;
        }
        Object message = read(bytes, from);
        if (message == UNREADABLE) {
            return;
        }
        try {
            handler.accept((QPlayer) (Object) player, cast(message));
        } catch (RuntimeException | LinkageError e) {
            LOGGER.error("The handler for {}'s message {} from {} failed; the server carries on", owner(), id, from, e);
        }
    }

    /** The message, or {@link #UNREADABLE} after logging why. */
    private @Nullable Object read(byte[] bytes, String from) {
        try {
            return reader.read(new MessageBuffers.Input(bytes));
        } catch (RuntimeException | LinkageError e) {
            LOGGER.error("Couldn't read {}'s message {} from {}, so it's dropped", owner(), id, from, e);
            return UNREADABLE;
        }
    }

    @SuppressWarnings("unchecked")
    private M cast(@Nullable Object message) {
        return (M) message;
    }

    @Override
    public String toString() {
        return "MessageType[" + id + "]";
    }
}
