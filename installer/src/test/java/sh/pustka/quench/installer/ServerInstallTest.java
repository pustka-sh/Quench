package sh.pustka.quench.installer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ServerInstallTest {
    @TempDir
    Path temp;
    private Bundle bundle;
    private final List<String> log = new ArrayList<>();
    /** Fails the test if an install tries to download, since every test here hands it a server jar. */
    private final Mojang noDownloads = new Mojang("test", log::add) {
        @Override
        void downloadServer(String minecraft, Path target) {
            throw new AssertionError("The install tried to download the server");
        }
    };

    @BeforeEach
    void loadBundle() throws IOException {
        bundle = Bundle.load();
    }

    /** A small stand-in for Mojang's bundler jar, in its format: two libraries (one with a space in its path) and the server. */
    static final class FakeBundler {
        String version;
        final Map<String, byte[]> libraries = new LinkedHashMap<>();
        final Map<String, String> listedHashes = new LinkedHashMap<>();
        byte[] server = "the server's classes".getBytes(StandardCharsets.UTF_8);
        String mainClass = ServerInstall.VANILLA_MAIN;

        FakeBundler(String version) {
            this.version = version;
            libraries.put("com/example/a/1.0/a-1.0.jar", "library a".getBytes(StandardCharsets.UTF_8));
            libraries.put("org/example/b b/2.0/b b-2.0.jar", "library b".getBytes(StandardCharsets.UTF_8));
        }

        Path write(Path file) throws IOException {
            String serverPath = version + "/server-" + version + ".jar";
            StringBuilder librariesList = new StringBuilder();
            StringBuilder classpath = new StringBuilder();
            for (Map.Entry<String, byte[]> library : libraries.entrySet()) {
                String hash = listedHashes.getOrDefault(library.getKey(), Io.hash(library.getValue(), "SHA-256"));
                librariesList.append(hash).append('\t').append("com.example:lib:1.0").append('\t').append(library.getKey()).append('\n');
                classpath.append("libraries/").append(library.getKey()).append(';');
            }
            classpath.append("versions/").append(serverPath);
            Files.createDirectories(file.getParent());
            try (OutputStream out = Files.newOutputStream(file); ZipOutputStream zip = new ZipOutputStream(out)) {
                put(zip, "META-INF/MANIFEST.MF", "Manifest-Version: 1.0\nMain-Class: net.minecraft.bundler.Main\nBundler-Format: 1.0\n");
                put(zip, "META-INF/main-class", mainClass + "\n");
                put(zip, "META-INF/versions.list", Io.hash(server, "SHA-256") + "\t" + version + "\t" + serverPath + "\n");
                put(zip, "META-INF/libraries.list", librariesList.toString());
                put(zip, "META-INF/classpath-joined", classpath.toString());
                put(zip, "META-INF/versions/" + serverPath, server);
                for (Map.Entry<String, byte[]> library : libraries.entrySet()) {
                    put(zip, "META-INF/libraries/" + library.getKey(), library.getValue());
                }
            }
            return file;
        }

        private static void put(ZipOutputStream zip, String name, String text) throws IOException {
            put(zip, name, text.getBytes(StandardCharsets.UTF_8));
        }

        private static void put(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
            zip.putNextEntry(new ZipEntry(name));
            zip.write(bytes);
            zip.closeEntry();
        }
    }

    private void install(Path folder, Path serverJar) throws IOException {
        new ServerInstall(bundle, folder, log::add, noDownloads).install(serverJar, false);
    }

    @Test
    void unpacksTheServerAndWritesALaunchJarAndScripts() throws IOException {
        Path bundler = new FakeBundler(bundle.minecraft).write(temp.resolve("downloads/server.jar"));
        Path server = temp.resolve("my server");

        install(server, bundler);

        assertArrayEquals("the server's classes".getBytes(StandardCharsets.UTF_8),
                Files.readAllBytes(server.resolve("versions/" + bundle.minecraft + "/server-" + bundle.minecraft + ".jar")));
        assertEquals("library b", Files.readString(server.resolve("libraries/org/example/b b/2.0/b b-2.0.jar")));
        for (Bundle.Library library : bundle.libraries) {
            assertArrayEquals(bundle.read(library), Files.readAllBytes(server.resolve("libraries").resolve(library.path)));
        }

        try (JarFile jar = new JarFile(server.resolve(ServerInstall.LAUNCH_JAR).toFile())) {
            Attributes manifest = jar.getManifest().getMainAttributes();
            assertEquals(ServerLaunch.class.getName(), manifest.getValue(Attributes.Name.MAIN_CLASS));
            assertEquals("ALL-UNNAMED", manifest.getValue("Enable-Native-Access"));
            List<String> classpath = Arrays.asList(manifest.getValue(Attributes.Name.CLASS_PATH).split(" "));
            // The bundler's own order, then Quench's jars
            assertEquals(2 + 1 + bundle.libraries.size(), classpath.size());
            assertEquals("libraries/org/example/b%20b/2.0/b%20b-2.0.jar", classpath.get(1));
            assertEquals("versions/" + bundle.minecraft + "/server-" + bundle.minecraft + ".jar", classpath.get(2));
            assertEquals("libraries/" + bundle.libraries.get(0).path, classpath.get(3));
            // Each entry is a URL relative to the jar, as the JVM resolves it, even in a folder with a space in its name
            URI base = server.resolve(ServerInstall.LAUNCH_JAR).toUri();
            for (String entry : classpath) {
                assertTrue(Files.isRegularFile(Path.of(base.resolve(entry))), entry);
            }

            assertNotNull(jar.getEntry("sh/pustka/quench/installer/ServerLaunch.class"));
            Properties settings = new Properties();
            settings.load(jar.getInputStream(jar.getEntry("sh/pustka/quench/installer/" + ServerLaunch.SETTINGS)));
            assertEquals(bundle.minecraft, settings.getProperty("minecraft"));
            assertEquals("25", settings.getProperty("java"));
        }

        String bat = Files.readString(server.resolve("run.bat"));
        assertTrue(bat.contains("\r\n") && bat.contains("java @user_jvm_args.txt " + String.join(" ", JvmFlags.server(false))
                + " -jar quench-server.jar nogui %*"), bat);
        String sh = Files.readString(server.resolve("run.sh"));
        assertTrue(sh.startsWith("#!/usr/bin/env sh\n") && !sh.contains("\r") && sh.contains("exec java @user_jvm_args.txt "), sh);
        assertTrue(Files.readString(server.resolve("user_jvm_args.txt")).startsWith("#"));
        assertTrue(Files.isDirectory(server.resolve("mods")));
        assertFalse(Files.exists(server.resolve("eula.txt")), "the installer never touches the EULA");
    }

    @Test
    void installingAgainKeepsTheOwnersJvmOptionsAndUnpacksNothingNew() throws IOException {
        Path bundler = new FakeBundler(bundle.minecraft).write(temp.resolve("server.jar"));
        Path server = temp.resolve("server");
        install(server, bundler);
        Files.writeString(server.resolve("user_jvm_args.txt"), "-Xmx9G\n");
        log.clear();

        install(server, bundler);

        assertEquals("-Xmx9G\n", Files.readString(server.resolve("user_jvm_args.txt")));
        assertTrue(log.stream().anyMatch(line -> line.startsWith("Unpacked 0 of the server's 3 jars")), String.valueOf(log));
    }

    @Test
    void theScriptsKeepAClassDataArchiveWhenAsked() throws IOException {
        Path bundler = new FakeBundler(bundle.minecraft).write(temp.resolve("server.jar"));
        Path server = temp.resolve("server");

        new ServerInstall(bundle, server, log::add, noDownloads).install(bundler, true);

        String archive = "-XX:+AutoCreateSharedArchive -XX:SharedArchiveFile=.quench/quench-server.jsa";
        assertTrue(Files.readString(server.resolve("run.bat")).contains(archive));
        assertTrue(Files.readString(server.resolve("run.sh")).contains(archive));
    }

    @Test
    void usesServerJarInTheFolder() throws IOException {
        Path server = temp.resolve("server");
        new FakeBundler(bundle.minecraft).write(server.resolve("server.jar"));

        install(server, null);

        assertTrue(Files.isRegularFile(server.resolve(ServerInstall.LAUNCH_JAR)));
    }

    @Test
    void downloadsTheServerWhenTheFolderHasNone() throws IOException {
        Path server = temp.resolve("server");
        Path made = new FakeBundler(bundle.minecraft).write(temp.resolve("from-mojang.jar"));
        List<String> asked = new ArrayList<>();
        Mojang mojang = new Mojang("test", log::add) {
            @Override
            void downloadServer(String minecraft, Path target) throws IOException {
                asked.add(minecraft);
                Files.copy(made, target);
            }
        };

        new ServerInstall(bundle, server, log::add, mojang).install(null, false);

        assertEquals(List.of(bundle.minecraft), asked);
        assertTrue(Files.isRegularFile(server.resolve("server.jar")));
    }

    @Test
    void refusesAJarWhoseHashDoesNotMatchTheList() throws IOException {
        FakeBundler fake = new FakeBundler(bundle.minecraft);
        fake.listedHashes.put("com/example/a/1.0/a-1.0.jar", "00".repeat(32));
        Path bundler = fake.write(temp.resolve("server.jar"));

        InstallException e = assertThrows(InstallException.class, () -> install(temp.resolve("server"), bundler));

        assertTrue(e.getMessage().contains("SHA-256 mismatch"), e.getMessage());
        assertFalse(Files.exists(temp.resolve("server/libraries/com/example/a/1.0/a-1.0.jar")));
    }

    @Test
    void refusesAServerForAnotherMinecraft() throws IOException {
        Path bundler = new FakeBundler("1.21.11").write(temp.resolve("server.jar"));

        InstallException e = assertThrows(InstallException.class, () -> install(temp.resolve("server"), bundler));

        assertTrue(e.getMessage().contains("1.21.11") && e.getMessage().contains(bundle.minecraft), e.getMessage());
    }

    @Test
    void refusesAServerThatStartsSomewhereElse() throws IOException {
        FakeBundler fake = new FakeBundler(bundle.minecraft);
        fake.mainClass = "net.minecraft.server.NewMain";

        InstallException e = assertThrows(InstallException.class, () -> install(temp.resolve("server"), fake.write(temp.resolve("server.jar"))));

        assertTrue(e.getMessage().contains("net.minecraft.server.NewMain"), e.getMessage());
    }

    @Test
    void refusesPathsThatLeaveTheFolder() throws IOException {
        FakeBundler fake = new FakeBundler(bundle.minecraft);
        fake.libraries.put("../../escaped.jar", "evil".getBytes(StandardCharsets.UTF_8));

        InstallException e = assertThrows(InstallException.class, () -> install(temp.resolve("server"), fake.write(temp.resolve("server.jar"))));

        assertTrue(e.getMessage().contains("outside"), e.getMessage());
        assertFalse(Files.exists(temp.resolve("escaped.jar")));
    }

    @Test
    void readsJavaVersions() {
        assertEquals(8, ServerInstall.featureVersion("1.8.0_504"));
        assertEquals(25, ServerInstall.featureVersion("25.0.1"));
        assertEquals(21, ServerInstall.featureVersion("21"));
        assertEquals(25, ServerInstall.featureVersion("25-ea"));
        assertEquals(0, ServerInstall.featureVersion("unknown"));
    }

    @Test
    void escapesClassPathEntries() {
        assertEquals("libraries/a%20b/c+d.jar", ServerInstall.relativeUrl("libraries/a b/c+d.jar"));
    }
}
