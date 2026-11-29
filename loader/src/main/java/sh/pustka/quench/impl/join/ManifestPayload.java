package sh.pustka.quench.impl.join;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import sh.pustka.quench.impl.net.Messages;

/**
 * The server's manifest on its way to a client: the JSON as the server wrote it, so the client
 * fingerprints the same bytes. It's sent at the start of the configuration phase; vanilla clients
 * skip it as a payload they don't know.
 */
public record ManifestPayload(byte[] json) implements CustomPacketPayload {
    public static final Identifier ID = Identifier.fromNamespaceAndPath("quench", "manifest");
    public static final Type<ManifestPayload> TYPE = new Type<>(ID);
    /** The most a server's payload may hold, as Minecraft has it. */
    private static final int MAX = 1_048_576;
    static final StreamCodec<FriendlyByteBuf, ManifestPayload> CODEC = StreamCodec.of(
            (buf, payload) -> buf.writeBytes(payload.json()),
            buf -> {
                int length = buf.readableBytes();
                if (length > MAX) {
                    throw new IllegalArgumentException("The server's mod list is " + length + " bytes, more than a payload may hold");
                }
                byte[] json = new byte[length];
                buf.readBytes(json);
                return new ManifestPayload(json);
            });

    /** Lets Minecraft's payload codec find this one by id, in both directions. */
    static void register() {
        Messages.declareOwn(ID, CODEC);
    }

    @Override
    public Type<ManifestPayload> type() {
        return TYPE;
    }
}
