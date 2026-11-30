package sh.pustka.quench.installer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Milestone 6's gate, end to end: a player joins a modded server from a clean install in one
 * click. The installer sets up a real dedicated server with the example mod, and a clean launcher
 * folder; the client is started the way the launcher would start it, and joins the server by
 * quick play, as a click on Join would. A Java agent stands in for the player: on Quench's join
 * screen it ticks the box that trusts the mod's host and presses Download. Quench downloads the
 * mod from a loopback host, checks it, restarts the game with the server's profile, and joins.
 *
 * <p>The server runs in offline mode, since tests have no Microsoft account, in a folder of the
 * test's own, {@code loader/build/join-test/server}: the one place this test accepts Minecraft's
 * EULA, as the user agreed. It opens game windows, so it runs only with -Pinstaller.gameTests=true.
 */
class JoinTest {
    private static final Path TONGS_CACHE = Path.of(System.getProperty("quench.installer.tongsCache"));
    private static final String MINECRAFT = System.getProperty("quench.installer.minecraft");
    private static final String JAVA_25 = System.getProperty("quench.installer.java25");
    private static final Path ROOT = Path.of(System.getProperty("quench.installer.joinTest", "join-test"));
    private static final Path EXAMPLE_MOD = Path.of(System.getProperty("quench.installer.exampleMod", "example-mod-1.0.0.jar"));
    private static final Path AGENT = Path.of(System.getProperty("quench.installer.joinAgent", "join-agent.jar"));
    private static final String MOD_FILE = "example-mod-1.0.0.jar";

    @Test
    @Tag("game")
    void aPlayerJoinsAModdedServerFromACleanInstall() throws Exception {
        Path bundler = TONGS_CACHE.resolve("versions").resolve(MINECRAFT).resolve("server-bundle.jar");
        Path vanilla = TONGS_CACHE.resolve("versions").resolve(MINECRAFT).resolve(MINECRAFT + ".json");
        assumeTrue(Files.isRegularFile(bundler) && Files.isRegularFile(vanilla), "Tongs hasn't downloaded Minecraft " + MINECRAFT + " yet");
        assumeTrue(Files.isRegularFile(EXAMPLE_MOD), "The example mod isn't built: ./gradlew :example-mod:jar");
        assumeTrue(Files.isRegularFile(AGENT), "The join test's agent isn't built: ./gradlew :installer:joinAgentJar");
        Io.deleteTree(ROOT);
        Path serverFolder = Files.createDirectories(ROOT.resolve("server"));
        Path clientFolder = Files.createDirectories(ROOT.resolve("client"));
        Path agentFolder = Files.createDirectories(ROOT.resolve("agent"));
        Bundle bundle = Bundle.load();
        byte[] mod = Files.readAllBytes(EXAMPLE_MOD);

        List<String> hostRequests = new CopyOnWriteArrayList<>();
        HttpServer host = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        Map<String, byte[]> files = Map.of("/maven/" + MOD_FILE, mod,
                "/maven/" + MOD_FILE + ".sha512", (sha512(mod) + "  " + MOD_FILE + "\n").getBytes(StandardCharsets.UTF_8));
        host.createContext("/", exchange -> {
            hostRequests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
            byte[] body = files.get(exchange.getRequestURI().getPath());
            exchange.sendResponseHeaders(body == null ? 404 : 200, body == null ? -1 : body.length);
            if (body != null) {
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(body);
                }
            }
            exchange.close();
        });
        host.start();
        String modUrl = "http://127.0.0.1:" + host.getAddress().getPort() + "/maven/" + MOD_FILE;

        Process server = null;
        Process firstGame = null;
        try {
            // The server, set up by the installer, with the example mod and where players download it
            List<String> log = new ArrayList<>();
            new ServerInstall(bundle, serverFolder, log::add, new Mojang("test", log::add)).install(bundler, false);
            Files.copy(EXAMPLE_MOD, serverFolder.resolve("mods").resolve(MOD_FILE));
            // Only in this test's own server folder, as the user agreed
            Files.writeString(serverFolder.resolve("eula.txt"), "eula=true\n");
            int port = freePort();
            Files.writeString(serverFolder.resolve("server.properties"), String.join("\n",
                    // 26.3's servers start with the whitelist on
                    "online-mode=false", "white-list=false", "enforce-secure-profile=false", "server-port=" + port, "server-ip=127.0.0.1",
                    "level-type=minecraft\\:flat", "generate-structures=false", "view-distance=3", "simulation-distance=3",
                    "spawn-protection=0", "motd=Quench join test", "") );
            Files.createDirectories(serverFolder.resolve("config/quench"));
            Files.writeString(serverFolder.resolve("config/quench/sources.json"),
                    "{\"modrinth\": false, \"urls\": {\"examplemod\": \"" + modUrl + "\"}}\n");
            Path serverLog = serverFolder.resolve("console.log");
            server = new ProcessBuilder(JAVA_25, "--sun-misc-unsafe-memory-access=allow", "-jar", ServerInstall.LAUNCH_JAR, "nogui")
                    .directory(serverFolder.toFile()).redirectErrorStream(true).redirectOutput(serverLog.toFile()).start();
            waitFor(serverLog, "Done (", 240, server);
            waitFor(serverLog, "Players who join need 1 mod from this server", 30, server);

            // A clean launcher folder with Quench installed, and a fresh game folder
            Path minecraft = clientFolder.resolve(".minecraft");
            Files.createDirectories(minecraft.resolve("versions").resolve(MINECRAFT));
            Files.copy(vanilla, minecraft.resolve("versions").resolve(MINECRAFT).resolve(MINECRAFT + ".json"));
            new ClientInstall(bundle, minecraft, line -> { }).install(false, false);
            Path game = Files.createDirectories(clientFolder.resolve("game"));
            Files.writeString(game.resolve("options.txt"), "onboardAccessibility:false\n");
            Path arguments = launchArguments(bundle, minecraft, game, agentFolder, "127.0.0.1:" + port);
            Path firstLog = clientFolder.resolve("first-game.log");
            firstGame = new ProcessBuilder(JAVA_25, "@" + arguments).directory(game.toFile())
                    .redirectErrorStream(true).redirectOutput(firstLog.toFile()).start();
            firstGame.onExit().thenRun(() -> {
                try {
                    Files.writeString(agentFolder.resolve("first-exited.txt"), String.valueOf(System.currentTimeMillis()));
                } catch (IOException e) {
                    // Only for the report
                }
            });

            Path joined = agentFolder.resolve("joined.txt");
            Path failed = agentFolder.resolve("failed.txt");
            long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(8);
            while (!Files.exists(joined) && !Files.exists(failed) && System.nanoTime() < deadline) {
                Thread.sleep(500);
            }
            String report = report(agentFolder, firstLog, game, serverLog);
            assertFalse(Files.exists(failed), report);
            assertTrue(Files.exists(joined), "nobody joined in time\n" + report);

            // What the player saw, and that Download needed the trust box
            String screen = Files.readString(agentFolder.resolve("screen.txt"));
            assertTrue(screen.contains("Example Mod 1.0.0") && screen.contains("from 127.0.0.1"), screen);
            assertEquals("trust box: true, enabled before: false, after: true", Files.readString(agentFolder.resolve("pressed.txt")));
            // The restarted game ran the server's profile, with the mod, and joined
            String profile = "127.0.0.1_" + port;
            String joinedText = Files.readString(joined);
            assertTrue(joinedText.startsWith("profile=" + profile + "\n") && joinedText.contains("examplemod"), joinedText);
            assertTrue(firstGame.waitFor(60, TimeUnit.SECONDS), "the first game should exit once it has restarted");
            // The restarted game saw the first one exit, rather than giving up waiting on it
            String restartedLog = Files.readString(game.resolve("logs/latest.log"));
            assertFalse(restartedLog.contains("hasn't exited after 30 seconds"), restartedLog);
            waitFor(serverLog, "Dev joined the game", 30, server);
            Path downloaded = game.resolve("quench/servers").resolve(profile).resolve("mods").resolve(MOD_FILE);
            assertArrayEquals(mod, Files.readAllBytes(downloaded));
            assertTrue(Files.readString(game.resolve("quench/servers").resolve(profile).resolve("profile.json")).contains(sha512(mod)));
            assertTrue(Files.readString(game.resolve("quench/trusted-sources.json")).contains("\"127.0.0.1\""));
            // The server checked the URL's checksum once as it started; the client fetched it and the jar
            assertEquals(List.of("GET /maven/" + MOD_FILE + ".sha512", "GET /maven/" + MOD_FILE + ".sha512", "GET /maven/" + MOD_FILE), hostRequests);
        } finally {
            host.stop(0);
            stopGames(agentFolder, firstGame);
            if (server != null && server.isAlive()) {
                try (OutputStream console = server.getOutputStream()) {
                    console.write("stop\n".getBytes(StandardCharsets.UTF_8));
                } catch (IOException e) {
                    // It's gone already
                }
                if (!server.waitFor(60, TimeUnit.SECONDS)) {
                    server.destroyForcibly();
                }
            }
        }
    }

    /** The launcher's command for the installed version, as an argument file, plus the agent and quick play to the server. */
    private static Path launchArguments(Bundle bundle, Path minecraft, Path game, Path agentFolder, String address) throws IOException {
        Path repo = TONGS_CACHE.resolve("repo");
        Path clientJar = repo.resolve("net/minecraft/minecraft-client/" + MINECRAFT + "/minecraft-client-" + MINECRAFT + ".jar");
        LauncherModel.Launch launch = LauncherModel.resolve(minecraft, bundle.versionId(), repo, clientJar);
        Map<String, String> values = new HashMap<>();
        values.put("natives_directory", game.resolveSibling("natives").toString());
        values.put("launcher_name", "quench-join-test");
        values.put("launcher_version", "1");
        values.put("classpath", String.join(java.io.File.pathSeparator, launch.classpath().stream().map(Path::toString).toList()));
        values.put("auth_player_name", "Dev");
        values.put("version_name", bundle.versionId());
        values.put("game_directory", game.toString());
        values.put("assets_root", TONGS_CACHE.resolve("assets").toString());
        values.put("assets_index_name", launch.assetIndex());
        values.put("auth_uuid", "380df991-f603-344c-a090-369bad2a924a");
        values.put("auth_access_token", "0");
        values.put("clientid", "0");
        values.put("auth_xuid", "0");
        values.put("version_type", "release");

        List<String> arguments = new ArrayList<>(List.of(JvmFlags.launcherJavaArgs(null).split(" ")));
        arguments.addAll(LauncherModel.select(launch.jvmArguments(), values));
        arguments.add("-javaagent:" + AGENT + "=" + agentFolder);
        // Mojang's services fail at once instead of making the game wait on them
        arguments.add("-Dminecraft.api.discovery.host=http://127.0.0.1:" + freePort());
        arguments.add(launch.mainClass());
        arguments.addAll(LauncherModel.select(launch.gameArguments(), values));
        arguments.add("--quickPlayMultiplayer");
        arguments.add(address);
        StringBuilder text = new StringBuilder();
        for (String argument : arguments) {
            text.append('"').append(argument.replace("\\", "\\\\").replace("\"", "\\\"")).append("\"\n");
        }
        return Files.writeString(game.resolveSibling("arguments.txt"), text);
    }

    /** What each side wrote, for a failing assertion's message. */
    private static String report(Path agentFolder, Path firstLog, Path game, Path serverLog) throws IOException {
        StringBuilder report = new StringBuilder();
        try (var files = Files.list(agentFolder)) {
            for (Path file : files.sorted().toList()) {
                report.append("== agent ").append(file.getFileName()).append(": ").append(Files.readString(file)).append('\n');
            }
        }
        report.append("== first game, last lines:\n").append(tail(firstLog, 40));
        report.append("== the game's latest.log, last lines:\n").append(tail(game.resolve("logs/latest.log"), 40));
        report.append("== server, last lines:\n").append(tail(serverLog, 30));
        return report.toString();
    }

    private static String tail(Path file, int lines) throws IOException {
        if (!Files.isRegularFile(file)) {
            return "(none)\n";
        }
        List<String> all = Files.readAllLines(file, StandardCharsets.UTF_8);
        return String.join("\n", all.subList(Math.max(0, all.size() - lines), all.size())) + "\n";
    }

    private static void waitFor(Path log, String text, int seconds, Process process) throws IOException, InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (System.nanoTime() < deadline) {
            if (Files.isRegularFile(log) && Files.readString(log, StandardCharsets.UTF_8).contains(text)) {
                return;
            }
            if (!process.isAlive()) {
                break;
            }
            Thread.sleep(500);
        }
        throw new AssertionError("\"" + text + "\" never showed in " + log + ":\n" + tail(log, 60));
    }

    /** Ends this test's own games: the first one, and the one it restarted, by the process id its agent wrote. */
    private static void stopGames(Path agentFolder, Process firstGame) throws IOException, InterruptedException {
        Path restartedPid = agentFolder.resolve("restarted.pid");
        if (Files.isRegularFile(restartedPid)) {
            ProcessHandle.of(Long.parseLong(Files.readString(restartedPid).trim())).ifPresent(game -> {
                if (!game.onExit().completeOnTimeout(game, 60, TimeUnit.SECONDS).join().isAlive()) {
                    return;
                }
                game.destroyForcibly();
            });
        }
        if (firstGame != null && !firstGame.waitFor(5, TimeUnit.SECONDS)) {
            firstGame.destroyForcibly();
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static String sha512(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-512").digest(bytes));
    }
}
