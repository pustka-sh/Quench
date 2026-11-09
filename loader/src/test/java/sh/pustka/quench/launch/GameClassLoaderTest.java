package sh.pustka.quench.launch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Runs the real launch path and patches against the fake game jar built from
 * {@code src/fakeGame}, whose classes have the shapes the patches look for.
 */
class GameClassLoaderTest {
    private static URL fakeGame;
    private static URL loaderClasses;

    @BeforeAll
    static void locateJars() throws Exception {
        fakeGame = Path.of(System.getProperty("quench.test.fakeGame")).toUri().toURL();
        loaderClasses = Launch.class.getProtectionDomain().getCodeSource().getLocation();
    }

    @BeforeEach
    void setVersion() {
        // Launch.run overwrites this, and each new loader's Branding class reads it once
        System.setProperty("quench.version", "test");
    }

    private static GameClassLoader clientLoader() {
        return new GameClassLoader(new URL[] {fakeGame, loaderClasses}, GameClassLoaderTest.class.getClassLoader(), GamePatches.client());
    }

    @Test
    void gameClassesAreDefinedByTheGameLoader() throws Exception {
        try (GameClassLoader loader = clientLoader()) {
            assertSame(loader, loader.loadClass("net.minecraft.WorldVersion").getClassLoader());
        }
    }

    @Test
    void launchClassesComeFromTheParent() throws Exception {
        try (GameClassLoader loader = clientLoader()) {
            assertSame(Launch.class, loader.loadClass(Launch.class.getName()));
        }
    }

    @Test
    void clientAndServerReportTheQuenchBrand() throws Exception {
        try (GameClassLoader loader = clientLoader()) {
            Class<?> brand = loader.loadClass("net.minecraft.client.ClientBrandRetriever");
            assertEquals("quench", brand.getMethod("getClientModName").invoke(null));

            Object server = loader.loadClass("net.minecraft.server.MinecraftServer").getConstructor().newInstance();
            assertEquals("quench", server.getClass().getMethod("getServerModName").invoke(server));
        }
    }

    @Test
    void windowTitleShowsQuench() throws Exception {
        try (GameClassLoader loader = clientLoader()) {
            Object minecraft = loader.loadClass("net.minecraft.client.Minecraft").getConstructor().newInstance();
            assertEquals("Minecraft 1.0-test (Quench test)", minecraft.getClass().getMethod("title").invoke(minecraft));
        }
    }

    @Test
    void titleScreenDrawsAQuenchLineAboveTheVersion() throws Exception {
        try (GameClassLoader loader = clientLoader()) {
            Class<?> graphicsClass = loader.loadClass("net.minecraft.client.gui.GuiGraphicsExtractor");
            Object graphics = graphicsClass.getConstructor().newInstance();
            Object screen = loader.loadClass("net.minecraft.client.gui.screens.TitleScreen").getConstructor().newInstance();

            screen.getClass().getMethod("extractRenderState", graphicsClass, int.class, int.class, float.class)
                    .invoke(screen, graphics, 0, 0, 0f);

            // Same x and fading color as vanilla's line, one line height plus a pixel higher
            assertEquals(List.of("Minecraft 1.0-test@2,230#80ffffff", "Quench test@2,220#80ffffff"),
                    graphicsClass.getField("drawn").get(graphics));
        }
    }

    @Test
    void resourcesBothLoadersSeeAreListedOnce() throws Exception {
        try (URLClassLoader parent = new URLClassLoader(new URL[] {fakeGame}, null);
             GameClassLoader loader = new GameClassLoader(new URL[] {fakeGame}, parent, List.of())) {
            assertEquals(1, Collections.list(loader.getResources("fake-resource.txt")).size());
        }
    }

    @Test
    void resourcesInTheGamesJarsAreReadThroughTheLoadersOwnHandle() throws Exception {
        // The parent sees the same jar, as the system class path does in a real launch
        try (URLClassLoader parent = new URLClassLoader(new URL[] {fakeGame}, null);
             GameClassLoader loader = new GameClassLoader(new URL[] {fakeGame}, parent, List.of())) {
            try (InputStream in = loader.getResourceAsStream("fake-resource.txt")) {
                assertTrue(new String(in.readAllBytes(), StandardCharsets.UTF_8).startsWith("Listed once"));
                // Not through a jar: URL, whose first read from a signed jar sets up the signature check
                assertFalse(in.getClass().getName().contains("JarURLConnection"), in.getClass().getName());
            }
            assertNull(loader.getResourceAsStream("missing.txt"));
        }
    }

    @Test
    void resourcesOnlyTheParentHasAreReadTheUsualWay(@TempDir Path folder) throws Exception {
        Files.writeString(folder.resolve("only-parent.txt"), "from the parent");
        try (URLClassLoader parent = new URLClassLoader(new URL[] {folder.toUri().toURL()}, null);
             GameClassLoader loader = new GameClassLoader(new URL[] {fakeGame}, parent, List.of());
             InputStream in = loader.getResourceAsStream("only-parent.txt")) {
            assertEquals("from the parent", new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @Test
    void openLooksInOneJarOrFolderAlone(@TempDir Path folder) throws Exception {
        Files.writeString(folder.resolve("a.json"), "{}");
        Path jar = Path.of(fakeGame.toURI());
        try (GameClassLoader loader = new GameClassLoader(new URL[] {fakeGame}, GameClassLoaderTest.class.getClassLoader(), List.of())) {
            try (InputStream in = loader.open(jar, "fake-resource.txt")) {
                assertTrue(new String(in.readAllBytes(), StandardCharsets.UTF_8).startsWith("Listed once"));
            }
            assertNull(loader.open(jar, "a.json"));
            try (InputStream in = loader.open(folder, "a.json")) {
                assertEquals("{}", new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
            assertNull(loader.open(folder, "fake-resource.txt"));
        }
    }

    @Test
    void launchRunsMinecraftsMainInTheGameLoader() throws Throwable {
        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        try (URLClassLoader classpath = new URLClassLoader(new URL[] {fakeGame}, null)) {
            Launch.run("client", "net.minecraft.client.main.Main", GamePatches.client(), new String[] {"--demo"}, classpath);

            assertEquals("quench-game", System.getProperty("fake.main.loader"));
            assertEquals("quench", System.getProperty("fake.main.brand"));
            assertEquals("--demo", System.getProperty("fake.main.args"));
        } finally {
            Thread.currentThread().setContextClassLoader(previous);
        }
    }
}
