package sh.pustka.quench.impl.join;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.charset.StandardCharsets;
import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.common.custom.DiscardedPayload;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import sh.pustka.quench.impl.net.Messages;

/**
 * The summary in status responses, through a codec wrapped as Quench wraps {@code ServerStatus}'s,
 * and the manifest's payload through Minecraft's payload codec. The status record here stands in
 * for {@code ServerStatus}, whose codec needs Minecraft's text components.
 */
class StatusSummaryTest {
    record Status(String description) {
    }

    private static final Codec<Status> VANILLA = RecordCodecBuilder.create(i -> i.group(
            Codec.STRING.fieldOf("description").forGetter(Status::description)).apply(i, Status::new));
    private static final StatusSummary SUMMARY = new StatusSummary("0.1.0", 2, 1234, "0123456789abcdef0123456789abcdef");

    @AfterEach
    void noServer() {
        StatusSummary.server = () -> null;
    }

    @Test
    void aServerAddsItsSummaryWhichVanillaIgnores() {
        StatusSummary.server = () -> SUMMARY;
        JsonElement json = StatusSummary.wrap(VANILLA).encodeStart(JsonOps.INSTANCE, new Status("A server")).getOrThrow();

        JsonObject quench = json.getAsJsonObject().getAsJsonObject("quench");
        assertEquals("0.1.0", quench.get("version").getAsString());
        assertEquals(2, quench.get("mods").getAsInt());
        assertEquals(1234, quench.get("size").getAsLong());
        assertEquals(SUMMARY.fingerprint(), quench.get("manifest").getAsString());
        assertEquals(new Status("A server"), VANILLA.parse(JsonOps.INSTANCE, json).getOrThrow(), "a vanilla client reads the rest as before");
    }

    @Test
    void aClientKeepsTheSummaryWithTheStatusItCameWith() {
        StatusSummary.server = () -> SUMMARY;
        Codec<Status> codec = StatusSummary.wrap(VANILLA);
        JsonElement json = codec.encodeStart(JsonOps.INSTANCE, new Status("A server")).getOrThrow();
        StatusSummary.server = () -> null;

        Status decoded = codec.parse(JsonOps.INSTANCE, json).getOrThrow();
        Status other = codec.parse(JsonOps.INSTANCE, codec.encodeStart(JsonOps.INSTANCE, new Status("A server")).getOrThrow()).getOrThrow();

        assertEquals(decoded, other, "the same status, from two servers");
        assertNull(StatusSummary.take(other), "but only the first came with a summary");
        assertEquals(SUMMARY, StatusSummary.take(decoded));
        assertNull(StatusSummary.take(decoded), "taken once");
    }

    @Test
    void aSummaryThatDoesntReadIsDropped() {
        JsonObject json = new JsonObject();
        json.addProperty("description", "A server");
        JsonObject quench = new JsonObject();
        quench.addProperty("version", "0.1.0");
        quench.addProperty("mods", -3);
        quench.addProperty("size", 1);
        quench.addProperty("manifest", "not a fingerprint");
        json.add("quench", quench);

        Status decoded = StatusSummary.wrap(VANILLA).parse(JsonOps.INSTANCE, json).getOrThrow();

        assertEquals(new Status("A server"), decoded);
        assertNull(StatusSummary.take(decoded));
    }

    @Test
    void theManifestTravelsAsAPayloadVanillaSkips() {
        ManifestPayload.register();
        byte[] json = ManifestTest.example().toBytes();
        StreamCodec<FriendlyByteBuf, CustomPacketPayload> quench =
                CustomPacketPayload.codec(Messages.withModMessages(id -> DiscardedPayload.codec(id, 1_048_576)), List.of());
        StreamCodec<FriendlyByteBuf, CustomPacketPayload> vanilla = CustomPacketPayload.codec(id -> DiscardedPayload.codec(id, 1_048_576), List.of());

        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        quench.encode(buf, new ManifestPayload(json));
        FriendlyByteBuf copy = new FriendlyByteBuf(buf.copy());

        assertArrayEquals(json, assertInstanceOf(ManifestPayload.class, quench.decode(buf)).json());
        assertInstanceOf(DiscardedPayload.class, vanilla.decode(copy));
        assertEquals(ManifestTest.example(), Manifest.parse(new String(json, StandardCharsets.UTF_8)));
    }
}
