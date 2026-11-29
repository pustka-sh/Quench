package sh.pustka.quench.installer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Runs the built installer jar as players run it, in a process of its own: on Java 8, the oldest
 * Java it's built for, and the server it sets up on Java 25.
 */
class InstallerJarTest {
    private static final Path JAR = Path.of(System.getProperty("quench.installer.jar"));
    private static final String JAVA_8 = System.getProperty("quench.installer.java8");
    private static final String JAVA_25 = System.getProperty("quench.installer.java25");
    private static final Path TONGS_CACHE = Path.of(System.getProperty("quench.installer.tongsCache"));
    private static final String MINECRAFT = System.getProperty("quench.installer.minecraft");

    @TempDir
    Path temp;

    record Result(int exit, String output) {
    }

    static Result run(Path workingDir, long timeoutSeconds, String... command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).directory(workingDir.toFile()).redirectErrorStream(true).start();
        // Nothing types into it: a server waiting on its console sees the end of input
        process.getOutputStream().close();
        // Read on another thread, so a chatty process never blocks on a full pipe
        StringBuilder output = new StringBuilder();
        Thread reader = Thread.ofPlatform().start(() -> {
            try {
                output.append(new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
            } catch (IOException e) {
                output.append(e);
            }
        });
        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
            reader.join(5000);
            throw new AssertionError("Timed out after " + timeoutSeconds + " s: " + String.join(" ", command) + "\n" + output);
        }
        reader.join();
        return new Result(process.exitValue(), output.toString());
    }

    @Test
    void runsOnJava8() throws Exception {
        Result result = run(temp, 60, JAVA_8, "-jar", JAR.toString(), "--version");

        assertEquals(0, result.exit(), result.output());
        assertTrue(result.output().startsWith("Quench installer "), result.output());
    }

    @Test
    void installsTheClientFromTheCommandLineOnJava8() throws Exception {
        Path minecraft = Files.createDirectories(temp.resolve(".minecraft"));
        Files.writeString(minecraft.resolve("launcher_profiles.json"), "{\"profiles\": {}, \"settings\": {}, \"version\": 3}");

        Result result = run(temp, 60, JAVA_8, "-jar", JAR.toString(), "client", "--dir", minecraft.toString(), "--mc", MINECRAFT);

        assertEquals(0, result.exit(), result.output());
        String id = Bundle.load().versionId();
        assertTrue(Files.isRegularFile(minecraft.resolve("versions").resolve(id).resolve(id + ".json")));
        assertTrue(Files.readString(minecraft.resolve("launcher_profiles.json")).contains("\"lastVersionId\" : \"" + id + "\""));
    }

    @Test
    void refusesAnotherMinecraftVersion() throws Exception {
        Result result = run(temp, 60, JAVA_8, "-jar", JAR.toString(), "client", "--dir", temp.toString(), "--mc", "1.21.11");

        assertEquals(2, result.exit(), result.output());
        assertTrue(result.output().contains("This installer is for Minecraft " + MINECRAFT), result.output());
    }

    /**
     * The real server, from Tongs' cache, set up by the installer on Java 8 and started through its
     * launch jar on Java 25. With no eula.txt, Minecraft stops at the EULA, which this never accepts.
     */
    @Test
    void theRealServerStartsThroughTheLaunchJarUpToTheEula() throws Exception {
        Path bundler = TONGS_CACHE.resolve("versions").resolve(MINECRAFT).resolve("server-bundle.jar");
        assumeTrue(Files.isRegularFile(bundler), "Tongs hasn't downloaded the Minecraft server yet: run a server task once");
        Path server = temp.resolve("server");

        Result install = run(temp, 120, JAVA_8, "-jar", JAR.toString(), "server", "--dir", server.toString(), "--server-jar", bundler.toString());
        assertEquals(0, install.exit(), install.output());

        Result start = run(server, 180, JAVA_25, "--sun-misc-unsafe-memory-access=allow", "-jar", ServerInstall.LAUNCH_JAR, "nogui");

        assertEquals(0, start.exit(), start.output());
        assertTrue(start.output().contains("Quench " + Bundle.load().quench + " is starting the Minecraft server"), start.output());
        assertTrue(start.output().contains("You need to agree to the EULA in order to run the server"), start.output());
        assertTrue(Files.readString(server.resolve("eula.txt")).contains("eula=false"));
    }

    /** On a Java older than 25, the launch jar says which Java the server needs instead of failing on a class version. */
    @Test
    void theLaunchJarExplainsATooOldJava() throws Exception {
        Path server = temp.resolve("server");
        Path bundler = new ServerInstallTest.FakeBundler(MINECRAFT).write(temp.resolve("server.jar"));
        List<String> log = new ArrayList<>();
        new ServerInstall(Bundle.load(), server, log::add, new Mojang("test", log::add)).install(bundler, false);

        Result start = run(server, 60, JAVA_8, "-jar", ServerInstall.LAUNCH_JAR, "nogui");

        assertEquals(1, start.exit(), start.output());
        assertTrue(start.output().contains("and Quench need Java 25 or newer, but this server was started with Java 1.8"), start.output());
    }
}
