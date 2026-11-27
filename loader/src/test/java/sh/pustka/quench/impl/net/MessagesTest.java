package sh.pustka.quench.impl.net;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.common.custom.DiscardedPayload;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Mods' messages through Minecraft's own payload codec, built as Quench's patch to
 * {@code CustomPacketPayload.codec} builds it. The test classpath has Minecraft's classes as they
 * are, so Identifier and BlockPos don't implement QId and QPos here: types are declared with an
 * Identifier, and ids and positions in messages are left to the example mod's check in the game.
 */
class MessagesTest {
    private static final Identifier GREETING = Identifier.fromNamespaceAndPath("testmod", "greeting");

    record Greeting(String text, int count) {
    }

    @AfterEach
    void forget() {
        Messages.clear();
    }

    private static MessageTypeImpl<Greeting> greeting() {
        return Messages.declare(GREETING, (message, out) -> out.writeString(message.text()).writeVarInt(message.count()),
                in -> new Greeting(in.readString(), in.readVarInt()));
    }

    /** What the patched codec does: the id, then the mod's codec, the same as for Minecraft's payloads. */
    private static StreamCodec<FriendlyByteBuf, CustomPacketPayload> codec() {
        return CustomPacketPayload.codec(Messages.withModMessages(id -> DiscardedPayload.codec(id, Messages.MAX_FROM_SERVER)), List.of());
    }

    @Test
    void aMessageGoesThroughMinecraftsPayloadCodecAndBack() {
        MessageTypeImpl<Greeting> type = greeting();
        List<Greeting> received = new ArrayList<>();
        type.onClient(received::add);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());

        codec().encode(buf, type.payload(new Greeting("hello", 300), Messages.MAX_FROM_SERVER, "1 MiB"));
        assertEquals(GREETING, new FriendlyByteBuf(buf.copy()).readIdentifier(), "written after its id, as Minecraft writes payloads");
        CustomPacketPayload decoded = codec().decode(buf);

        assertInstanceOf(MessagePayload.class, decoded);
        assertEquals(GREETING, decoded.type().id());
        assertTrue(Messages.clientReceived(decoded));
        assertEquals(List.of(new Greeting("hello", 300)), received);
    }

    @Test
    void idsNobodyDeclaredStillGoToMinecraftsFallback() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeIdentifier(Identifier.fromNamespaceAndPath("othermod", "unknown"));
        buf.writeInt(42);

        CustomPacketPayload decoded = codec().decode(buf);

        assertInstanceOf(DiscardedPayload.class, decoded);
        assertFalse(Messages.clientReceived(decoded), "vanilla's own handling goes on for payloads that aren't mods' messages");
    }

    @Test
    void everyKindOfValueReadsBackAsItWasWritten() {
        UUID uuid = UUID.randomUUID();
        MessageBuffers.Output out = new MessageBuffers.Output();
        out.writeBoolean(true).writeByte(200).writeInt(-7).writeVarInt(1_000_000).writeLong(Long.MIN_VALUE).writeFloat(2.5f)
                .writeDouble(-0.125).writeString("über 🍎").writeUuid(uuid).writeBytes(new byte[] {1, 2, 3});

        MessageBuffers.Input in = new MessageBuffers.Input(out.toBytes());

        assertTrue(in.readBoolean());
        assertEquals((byte) 200, in.readByte());
        assertEquals(-7, in.readInt());
        assertEquals(1_000_000, in.readVarInt());
        assertEquals(Long.MIN_VALUE, in.readLong());
        assertEquals(2.5f, in.readFloat());
        assertEquals(-0.125, in.readDouble());
        assertEquals("über 🍎", in.readString());
        assertEquals(uuid, in.readUuid());
        assertArrayEquals(new byte[] {1, 2, 3}, in.readBytes());
        assertEquals(0, in.remaining());
    }

    @Test
    void aBadMessageIsDroppedAndAFailingHandlerDoesntStopTheGame() {
        MessageTypeImpl<Greeting> type = greeting();
        List<Greeting> received = new ArrayList<>();
        type.onClient(message -> {
            received.add(message);
            throw new IllegalStateException("the handler's bug");
        });

        // Too short: a length of 50 characters, then nothing
        type.receivedOnClient(new byte[] {50});
        assertEquals(List.of(), received, "a message that can't be read never reaches the handler");

        type.receivedOnClient(type.payload(new Greeting("hi", 1), Messages.MAX_FROM_SERVER, "1 MiB").bytes());
        assertEquals(List.of(new Greeting("hi", 1)), received, "the handler ran, and what it threw was logged");
    }

    /** A signal with nothing in it, which its reader gives back as null, still reaches the handler. */
    @Test
    void aMessageThatHoldsNothingStillArrives() {
        MessageTypeImpl<Object> ping = Messages.declare(Identifier.fromNamespaceAndPath("testmod", "ping"), (message, out) -> {}, in -> null);
        List<Object> received = new ArrayList<>();
        ping.onClient(received::add);

        ping.receivedOnClient(ping.payload(null, Messages.MAX_FROM_SERVER, "1 MiB").bytes());

        assertEquals(1, received.size());
        assertEquals(null, received.get(0));
    }

    @Test
    void messagesOverMinecraftsLimitAreRefusedWhenSent() {
        MessageTypeImpl<byte[]> big = Messages.declare(Identifier.fromNamespaceAndPath("testmod", "big"), (bytes, out) -> out.writeBytes(bytes),
                in -> in.readBytes());

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> big.payload(new byte[40_000], Messages.MAX_FROM_CLIENT, "32 KiB"));

        assertEquals("The message testmod:big comes to 40003 bytes, more than the 32 KiB Minecraft allows", e.getMessage());
    }

    @Test
    void eachIdHasOneTypeAndMinecraftsNamespaceIsMinecrafts() {
        greeting();

        IllegalArgumentException taken = assertThrows(IllegalArgumentException.class, MessagesTest::greeting);
        IllegalArgumentException vanilla = assertThrows(IllegalArgumentException.class, () -> Messages.declare(
                Identifier.withDefaultNamespace("brand"), (message, out) -> {}, in -> null));

        assertEquals("There's already a message type testmod:greeting, from a mod", taken.getMessage());
        assertEquals("Message types can't be in the minecraft namespace, which is Minecraft's own: minecraft:brand", vanilla.getMessage());
    }
}
