package sh.pustka.quench.impl.join;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.status.ClientboundStatusResponsePacket;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sh.pustka.quench.impl.Mods;

/**
 * The client's half of joining, called from patched vanilla code. The server list shows a Quench
 * server's summary; as the game joins, the server's manifest is checked against the game's mods,
 * and on a mismatch the game leaves at once and shows {@link JoinScreen}, which offers to download
 * the mods into the server's profile and restart.
 */
public final class JoinClient {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");
    /** Joins stopped for mods, by the connection's listener, until it makes its disconnect screen. */
    private static final Map<ClientCommonPacketListenerImpl, Pending> PENDING = Collections.synchronizedMap(new WeakHashMap<>());
    /** The server list's lines Quench added, so a new ping replaces its own line. */
    private static final Map<ServerData, Component> LINES = Collections.synchronizedMap(new WeakHashMap<>());

    private JoinClient() {
    }

    /** A join stopped for mods: what the server needs, and its manifest's fingerprint as the server sent it. */
    record Pending(ServerData server, Manifest manifest, String fingerprint, String reason) {
    }

    /**
     * Called at each return from the server list's {@code handleStatusResponse}, on a network
     * thread: a Quench server's summary goes in the tooltip over its player count.
     */
    public static void statusReceived(ServerData data, ClientboundStatusResponsePacket packet) {
        StatusSummary summary = StatusSummary.take(packet.status());
        if (summary == null) {
            return;
        }
        Component line = Component.literal(describe(summary, data)).withStyle(ChatFormatting.GRAY);
        List<Component> list = new ArrayList<>(data.playerList);
        Component old = LINES.put(data, line);
        if (old != null) {
            list.remove(old);
        }
        list.add(line);
        data.playerList = List.copyOf(list);
    }

    /** "Quench: 3 mods, 2.1 MB to download", or that they're in its profile already. */
    static String describe(StatusSummary summary, ServerData data) {
        if (summary.mods() == 0) {
            return "Quench: no mods needed";
        }
        String mods = summary.mods() + (summary.mods() == 1 ? " mod" : " mods");
        String recorded = ServerProfile.of(Mods.gameDirectory(), data.ip).recordedFingerprint();
        return summary.fingerprint().equals(recorded)
                ? "Quench: " + mods + ", downloaded"
                : "Quench: " + mods + ", " + Sizes.format(summary.size()) + " to download";
    }

    /**
     * Called at the start of the configuration phase's {@code handleCustomPayload}, on the main
     * thread: true for the server's manifest, which it handles. If the game's mods don't match,
     * the game leaves the server, and {@link #disconnectScreen} shows what it needs.
     */
    public static boolean configurationPayload(ClientCommonPacketListenerImpl listener, Connection connection, ServerData server,
                                               CustomPacketPayload payload) {
        if (!(payload instanceof ManifestPayload received)) {
            return false;
        }
        Manifest manifest;
        try {
            manifest = Manifest.parse(new String(received.json(), StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            LOGGER.warn("Leaving the server: its mod list can't be read: {}", e.getMessage());
            connection.disconnect(Component.literal("Quench can't read this server's mod list: " + e.getMessage()));
            return true;
        }
        String reason = ModMatch.mismatch(manifest, Mods.all(), ModHashes::of);
        if (reason == null) {
            if (!manifest.mods().isEmpty()) {
                LOGGER.info("This game has the server's {} {}", manifest.mods().size(), manifest.mods().size() == 1 ? "mod" : "mods");
            }
            return true;
        }
        LOGGER.info("Leaving the server for its mods: {}", reason);
        if (server == null) {
            connection.disconnect(Component.literal(reason));
            return true;
        }
        PENDING.put(listener, new Pending(server, manifest, Hashes.fingerprint(received.json()), reason));
        connection.disconnect(Component.literal(reason));
        return true;
    }

    /**
     * Called at the start of {@code createDisconnectScreen}: after leaving a server for its mods,
     * the join screen, which lists them; otherwise null, for vanilla's.
     */
    public static Screen disconnectScreen(ClientCommonPacketListenerImpl listener, Screen postDisconnectScreen, DisconnectionDetails details) {
        Pending pending = PENDING.remove(listener);
        if (pending == null) {
            return null;
        }
        Screen parent = postDisconnectScreen != null ? postDisconnectScreen : new JoinMultiplayerScreen(new TitleScreen());
        try {
            return JoinScreen.create(parent, pending, Minecraft.getInstance().gameDirectory.toPath());
        } catch (IOException | RuntimeException e) {
            LOGGER.error("Couldn't show the mods this server needs", e);
            return null;
        }
    }
}
