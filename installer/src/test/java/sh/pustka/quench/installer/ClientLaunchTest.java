package sh.pustka.quench.installer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Resolves the installed version through vanilla's the way the official launcher does, using the
 * real 26.3 version JSON and game files from Tongs' cache, and starts the game from it.
 */
class ClientLaunchTest {
    private static final Path TONGS_CACHE = Path.of(System.getProperty("quench.installer.tongsCache"));
    private static final String MINECRAFT = System.getProperty("quench.installer.minecraft");
    private static final String JAVA_25 = System.getProperty("quench.installer.java25");

    @TempDir
    Path temp;
    private Bundle bundle;
    private Path minecraft;

    @BeforeEach
    void installIntoAFreshLauncherFolder() throws IOException {
        Path vanilla = TONGS_CACHE.resolve("versions").resolve(MINECRAFT).resolve(MINECRAFT + ".json");
        assumeTrue(Files.isRegularFile(vanilla), "Tongs hasn't downloaded Minecraft " + MINECRAFT + " yet");
        bundle = Bundle.load();
        minecraft = temp.resolve(".minecraft");
        Files.createDirectories(minecraft.resolve("versions").resolve(MINECRAFT));
        Files.copy(vanilla, minecraft.resolve("versions").resolve(MINECRAFT).resolve(MINECRAFT + ".json"));
        new ClientInstall(bundle, minecraft, line -> { }).install(false);
    }

    private LauncherModel.Launch resolve() throws IOException {
        Path repo = TONGS_CACHE.resolve("repo");
        Path clientJar = repo.resolve("net/minecraft/minecraft-client/" + MINECRAFT + "/minecraft-client-" + MINECRAFT + ".jar");
        return LauncherModel.resolve(minecraft, bundle.versionId(), repo, clientJar);
    }

    @Test
    void theInstalledVersionResolvesThroughVanillasLikeTheLauncher() throws Exception {
        LauncherModel.Launch launch = resolve();

        assertEquals(ClientInstall.MAIN_CLASS, launch.mainClass());
        for (Path entry : launch.classpath()) {
            assertTrue(Files.isRegularFile(entry), "missing from the class path: " + entry);
        }
        // Quench's own jars come from the launcher folder, ahead of the game's
        for (int i = 0; i < bundle.libraries.size(); i++) {
            assertEquals(minecraft.resolve("libraries").resolve(bundle.libraries.get(i).path), launch.classpath().get(i));
        }
        assertTrue(launch.classpath().getLast().getFileName().toString().startsWith("minecraft-client-"));

        // The launcher would find Quench's main class on that class path
        URL[] urls = new URL[launch.classpath().size()];
        for (int i = 0; i < urls.length; i++) {
            urls[i] = launch.classpath().get(i).toUri().toURL();
        }
        try (URLClassLoader loader = new URLClassLoader(urls, ClassLoader.getPlatformClassLoader())) {
            assertEquals(ClientInstall.MAIN_CLASS, Class.forName(launch.mainClass(), false, loader).getName());
        }
    }

    /**
     * Starts the game the way the launcher would start the installed version, with the benchmark's
     * probe, which ends it once the title screen is up. It opens the game's window, so it runs only
     * with -Pinstaller.gameTests=true.
     */
    @Test
    @Tag("game")
    void theInstalledVersionStartsToTheTitleScreen() throws Exception {
        Path probe = Path.of(System.getProperty("quench.installer.probe"));
        assumeTrue(Files.isRegularFile(probe), "The benchmark's probe isn't built: ./gradlew :bench:probeJar");
        LauncherModel.Launch launch = resolve();
        Path game = Files.createDirectories(temp.resolve("game"));
        // A fresh game folder would open Minecraft's accessibility onboarding before the title screen
        Files.writeString(game.resolve("options.txt"), "onboardAccessibility:false\n");
        Path result = temp.resolve("probe.json");

        Map<String, String> values = new HashMap<>();
        values.put("natives_directory", temp.resolve("natives").toString());
        values.put("launcher_name", "quench-installer-test");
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

        List<String> arguments = new ArrayList<>();
        // The installation sets no JVM arguments of its own, so the launcher applies Mojang's defaults
        arguments.addAll(LauncherModel.select(launch.defaultUserJvmArguments(), values));
        arguments.addAll(LauncherModel.select(launch.jvmArguments(), values));
        arguments.add("-javaagent:" + probe + "=" + result);
        // As the benchmark does: Mojang's services fail at once instead of making the game wait on them
        arguments.add("-Dminecraft.api.discovery.host=http://127.0.0.1:" + closedPort());
        arguments.add(launch.mainClass());
        arguments.addAll(LauncherModel.select(launch.gameArguments(), values));
        // An argument file, since the class path is longer than Windows allows on a command line
        Path argumentFile = temp.resolve("arguments.txt");
        StringBuilder text = new StringBuilder();
        for (String argument : arguments) {
            text.append('"').append(argument.replace("\\", "\\\\").replace("\"", "\\\"")).append("\"\n");
        }
        Files.writeString(argumentFile, text);

        InstallerJarTest.Result run = InstallerJarTest.run(game, 240, JAVA_25, "@" + argumentFile);

        assertTrue(Files.isRegularFile(result), "the game never reached the title screen:\n" + run.output());
        Map<String, Object> probed = Json.object(Json.parse(Files.readString(result)), "probe result");
        assertEquals("title_screen", probed.get("event"));
        assertTrue(String.valueOf(probed.get("screen")).endsWith("TitleScreen"), String.valueOf(probed.get("screen")));
        assertTrue(run.output().contains("Quench " + bundle.quench + " is starting the Minecraft client"), run.output());
    }

    private static int closedPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }
}
