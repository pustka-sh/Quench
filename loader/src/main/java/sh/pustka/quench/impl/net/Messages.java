package sh.pustka.quench.impl.net;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.PacketUtils;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.net.MessageType;
import sh.pustka.quench.impl.ModOwners;

/**
 * Mods' message types, and the hooks that carry their messages. Each is a custom payload of
 * Minecraft's, with the type's id and the bytes its writer wrote; Minecraft's own payload codec
 * finds the type by id, as it does for its own payloads, through Quench's patch to it.
 */
public final class Messages {
    /** The most a payload can hold from the server, and from a client, as Minecraft has it. */
    static final int MAX_FROM_SERVER = 1_048_576;
    static final int MAX_FROM_CLIENT = 32_767;
    private static final Map<Identifier, MessageTypeImpl<?>> TYPES = new ConcurrentHashMap<>();
    /** Quench's own payloads, which aren't mods' messages: the server's manifest, for one. */
    private static final Map<Identifier, StreamCodec<FriendlyByteBuf, ? extends CustomPacketPayload>> OWN = new ConcurrentHashMap<>();

    private Messages() {
    }

    /** Lets Minecraft's payload codec find one of Quench's own payloads by its id, in every phase and direction. */
    public static void declareOwn(Identifier id, StreamCodec<FriendlyByteBuf, ? extends CustomPacketPayload> codec) {
        OWN.put(id, codec);
    }

    public static <M> MessageType<M> declare(QId id, MessageType.Writer<M> writer, MessageType.Reader<M> reader) {
        return declare((Identifier) (Object) Objects.requireNonNull(id, "id"), writer, reader);
    }

    /** Tests call this one, since their Identifier isn't patched to be a QId. */
    static <M> MessageTypeImpl<M> declare(Identifier identifier, MessageType.Writer<M> writer, MessageType.Reader<M> reader) {
        Objects.requireNonNull(writer, "writer");
        Objects.requireNonNull(reader, "reader");
        if (identifier.getNamespace().equals(Identifier.DEFAULT_NAMESPACE)) {
            throw new IllegalArgumentException("Message types can't be in the minecraft namespace, which is Minecraft's own: " + identifier);
        }
        MessageTypeImpl<M> type = new MessageTypeImpl<>(identifier, ModOwners.caller(), writer, reader);
        MessageTypeImpl<?> taken = TYPES.putIfAbsent(identifier, type);
        if (taken != null) {
            throw new IllegalArgumentException("There's already a message type " + identifier + ", from " + taken.owner());
        }
        return type;
    }

    /**
     * Called at the start of the patched {@code CustomPacketPayload.codec}, which builds each
     * direction's payload codec: mods' types come before the fallback, which drops payloads nobody
     * knows. The fallback is asked each time, so types declared later are found too.
     */
    @SuppressWarnings("unchecked")
    public static <B extends FriendlyByteBuf> CustomPacketPayload.FallbackProvider<B> withModMessages(CustomPacketPayload.FallbackProvider<B> fallback) {
        return id -> {
            StreamCodec<FriendlyByteBuf, ? extends CustomPacketPayload> own = OWN.get(id);
            if (own != null) {
                return (StreamCodec<B, CustomPacketPayload>) (StreamCodec<?, ?>) own;
            }
            MessageTypeImpl<?> type = TYPES.get(id);
            // A message's codec only uses what every FriendlyByteBuf has, so it suits each direction's
            return type != null ? (StreamCodec<B, MessagePayload>) (StreamCodec<?, ?>) type.codec() : fallback.create(id);
        };
    }

    /**
     * Called at the start of {@code ClientPacketListener.handleCustomPayload}, on the client's main
     * thread: true for a mod's message, which it hands to the type's handler.
     */
    public static boolean clientReceived(CustomPacketPayload payload) {
        if (payload instanceof MessagePayload message) {
            message.messageType().receivedOnClient(message.bytes());
            return true;
        }
        return false;
    }

    /**
     * Called at the start of {@code ServerGamePacketListenerImpl.handleCustomPayload}, which is
     * empty in vanilla. It runs on a network thread first: a mod's message is then sent on to the
     * server thread, as Minecraft's own packets are, and handed over there.
     */
    public static void serverReceived(ServerGamePacketListenerImpl listener, ServerboundCustomPayloadPacket packet) {
        if (packet.payload() instanceof MessagePayload message) {
            PacketUtils.ensureRunningOnSameThread(packet, listener, listener.player.level());
            message.messageType().receivedOnServer(listener.player, message.bytes());
        }
    }

    /** For tests: forgets every type. */
    static void clear() {
        TYPES.clear();
    }
}
