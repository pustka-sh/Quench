package sh.pustka.quench.impl.join;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import net.minecraft.network.Connection;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sh.pustka.quench.impl.Mods;

/**
 * The server's half of joining: it builds the manifest once, on a thread of its own, then sends
 * it to each player at the start of the configuration phase and puts its summary in status
 * responses. A dedicated server starts building as it boots; singleplayer's server only when a
 * player from outside joins or pings it, once it's opened to LAN.
 */
public final class JoinServer {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");
    /**
     * How long the first player to join waits for the manifest, at most, if they join while
     * Modrinth is still being asked. Past it they get one made from what this server already
     * knew, and the next player the full one.
     */
    private static final long WAIT_MS = 3_000;
    private static CompletableFuture<Built> building;

    private JoinServer() {
    }

    /** The manifest, the JSON sent, and its fingerprint. */
    record Built(Manifest manifest, byte[] json, String fingerprint) {
        static Built of(Manifest manifest) {
            byte[] json = manifest.toBytes();
            return new Built(manifest, json, Hashes.fingerprint(json));
        }

        StatusSummary summary() {
            return new StatusSummary(manifest.quench(), manifest.mods().size(), manifest.totalSize(), fingerprint);
        }
    }

    /**
     * Called once Minecraft has booted: Quench's payload is made known, and a dedicated server
     * starts building its manifest. A client hashes its own mods, ready to compare with a server's;
     * the classes with client types load only once a hook calls them.
     */
    public static void onBootstrap(boolean dedicated) {
        ManifestPayload.register();
        StatusSummary.server = JoinServer::statusSummary;
        if (dedicated) {
            start();
        } else {
            ModHashes.start();
        }
    }

    /** Starts building the manifest; later calls give the same build. */
    public static synchronized CompletableFuture<Built> start() {
        if (building == null) {
            building = CompletableFuture.supplyAsync(() -> build(true), command -> Thread.ofPlatform().daemon().name("Quench join manifest").start(command));
        }
        return building;
    }

    /** The summary for a status response, on a network thread: null until the manifest is ready, since a status never waits. */
    static StatusSummary statusSummary() {
        Built built = start().getNow(null);
        return built == null ? null : built.summary();
    }

    /** @param network false to ask nothing of Modrinth or other hosts, using only what earlier starts learned */
    private static Built build(boolean network) {
        List<ServerManifest.ServerMod> mods = Mods.all().stream()
                .map(mod -> new ServerManifest.ServerMod(mod.id(), mod.name(), mod.version(), mod.environment(), mod.paths()))
                .toList();
        ServerManifest.Result result = ServerManifest.build(mods, Mods.gameDirectory(), System.getProperty("quench.minecraftVersion", "unknown"),
                System.getProperty("quench.version", "dev"), network);
        if (network) {
            result.warnings().forEach(LOGGER::warn);
            LOGGER.info(result.summary());
        }
        return Built.of(result.manifest());
    }

    /**
     * Called at the start of {@code ServerConfigurationPacketListenerImpl.startConfiguration}, on a
     * network thread, before anything else is sent: the player's client compares the manifest with
     * its own mods first. Singleplayer's own player is skipped, since it runs the same game.
     */
    public static void startConfiguration(ServerConfigurationPacketListenerImpl listener, Connection connection) {
        if (connection.isMemoryConnection()) {
            return;
        }
        Built built;
        try {
            built = start().get(WAIT_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            LOGGER.info("{} joined while this server's mods are still being looked up on Modrinth; they get the mods it already knew",
                    listener.getOwner().name());
            built = build(false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        } catch (ExecutionException e) {
            LOGGER.error("Couldn't build the list of mods players need, so {} gets none", listener.getOwner().name(), e.getCause());
            return;
        }
        listener.send(new ClientboundCustomPayloadPacket(new ManifestPayload(built.json())));
    }
}
