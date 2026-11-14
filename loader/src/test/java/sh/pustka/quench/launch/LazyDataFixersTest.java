package sh.pustka.quench.launch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.datafixers.DSL;
import com.mojang.datafixers.DataFixer;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The data fixers are built only when something older than the game needs upgrading, and then
 * do vanilla's work. The fake game's {@code DataFixers} is vanilla's, with Mojang's real
 * DataFixerUpper and two schemas, at data versions 4000 and 5000, the game's own; its file fixer
 * has one fix, at 4800.
 */
class LazyDataFixersTest {
    private static final DSL.TypeReference FAKE = () -> "fake";
    private static URL fakeGame;
    private static URL loaderClasses;

    @BeforeAll
    static void locateJars() throws Exception {
        fakeGame = Path.of(System.getProperty("quench.test.fakeGame")).toUri().toURL();
        loaderClasses = Launch.class.getProtectionDomain().getCodeSource().getLocation();
    }

    @BeforeEach
    void clearProperties() {
        for (String key : List.of("fake.dataFixers.builds", "fake.fileFixer.fixedBy", "fake.fileFixer.appliedBy")) {
            System.clearProperty(key);
        }
        System.setProperty("quench.version", "test");
    }

    @AfterEach
    void clearSwitch() {
        System.clearProperty("quench.lazyDataFixers");
    }

    private static int builds() {
        return Integer.getInteger("fake.dataFixers.builds", 0);
    }

    private static Dynamic<JsonElement> data() {
        return new Dynamic<>(JsonOps.INSTANCE, new JsonPrimitive("data"));
    }

    /** A world's level data, saved at a data version. */
    private static Dynamic<JsonElement> levelData(int version) {
        JsonObject level = new JsonObject();
        level.addProperty("DataVersion", version);
        level.addProperty("LevelName", "test");
        return new Dynamic<>(JsonOps.INSTANCE, level);
    }

    /** The fake game's {@code DataFixers}, as the game sees it through Quench's loader. */
    private record Game(GameClassLoader loader, Class<?> dataFixers) implements AutoCloseable {
        static Game start() throws Exception {
            GameClassLoader loader = new GameClassLoader(new URL[] {fakeGame, loaderClasses}, LazyDataFixersTest.class.getClassLoader(), GamePatches.server());
            return new Game(loader, loader.loadClass("net.minecraft.util.datafix.DataFixers"));
        }

        DataFixer dataFixer() throws Exception {
            return (DataFixer) call(dataFixers.getMethod("getDataFixer"), null);
        }

        Object fileFixer() throws Exception {
            return call(dataFixers.getMethod("getFileFixer"), null);
        }

        CompletableFuture<?> optimize(Set<DSL.TypeReference> types) throws Exception {
            return (CompletableFuture<?>) call(dataFixers.getMethod("optimize", Set.class), null, types);
        }

        boolean requiresFileFixing(Object fileFixer, int version) throws Exception {
            return (boolean) call(fileFixer.getClass().getMethod("requiresFileFixing", int.class), fileFixer, version);
        }

        /**
         * Opens a world with the file fixer's three-argument {@code fix}, which vanilla's server and
         * world screen call on every world, given its level data; returns the upgraded level data.
         */
        Dynamic<?> fix(Object fileFixer, Dynamic<?> levelData) throws Exception {
            Method fix = List.of(fileFixer.getClass().getMethods()).stream()
                    .filter(method -> method.getName().equals("fix") && method.getParameterCount() == 3).findFirst().orElseThrow();
            return (Dynamic<?>) call(fix, fileFixer, null, levelData, null);
        }

        void applyFileFixers(Object fileFixer) throws Exception {
            Method apply = List.of(fileFixer.getClass().getMethods()).stream()
                    .filter(method -> method.getName().equals("applyFileFixers")).findFirst().orElseThrow();
            call(apply, fileFixer, null, 4700, 5000, Path.of("world"));
        }

        private static Object call(Method method, Object target, Object... arguments) throws Exception {
            try {
                return method.invoke(target, arguments);
            } catch (InvocationTargetException e) {
                throw e.getCause() instanceof Exception cause ? cause : e;
            }
        }

        @Override
        public void close() throws Exception {
            loader.close();
        }
    }

    @Test
    void currentDataNeedsNothingBuilt() throws Exception {
        try (Game game = Game.start()) {
            DataFixer fixer = game.dataFixer();
            assertTrue(game.optimize(Set.of(FAKE)).isDone(), "the client's startup has nothing to wait for");
            Dynamic<JsonElement> data = data();
            assertSame(data, fixer.update(FAKE, data, 5000, 5000), "current data comes back as it is, as from vanilla's fixer");
            Object fileFixer = game.fileFixer();
            assertFalse(game.requiresFileFixing(fileFixer, 5000));
            assertFalse(game.requiresFileFixing(fileFixer, 5100), "nor does a world from a newer version");
            assertEquals(0, builds());
        }
    }

    @Test
    void olderDataBuildsVanillasFixersOnce() throws Exception {
        try (Game game = Game.start()) {
            DataFixer fixer = game.dataFixer();
            Dynamic<JsonElement> upgraded = fixer.update(FAKE, data(), 4000, 5000);
            assertEquals(1, builds());
            assertEquals(new JsonPrimitive("data"), upgraded.getValue(), "vanilla's fixer upgraded it");
            fixer.update(FAKE, data(), 4000, 5000);
            assertEquals(1, builds());

            // The file fixer handed out from now on is the real one
            Object fileFixer = game.fileFixer();
            assertTrue(game.requiresFileFixing(fileFixer, 4700));
            assertTrue(game.requiresFileFixing(fileFixer, 4790));
            assertFalse(game.requiresFileFixing(fileFixer, 4800));
            game.fix(fileFixer, levelData(4700));
            assertEquals("4800", System.getProperty("fake.fileFixer.fixedBy"));
            assertEquals(1, builds());
        }
    }

    @Test
    void theStandInHandsOlderWorldsToTheRealFileFixer() throws Exception {
        try (Game game = Game.start()) {
            Object standIn = game.fileFixer();
            assertFalse(game.requiresFileFixing(standIn, 5000));
            assertEquals(0, builds());
            assertTrue(game.requiresFileFixing(standIn, 4700), "an older world asks the real file fixer");
            assertEquals(1, builds());
            game.fix(standIn, levelData(4700));
            assertEquals("4800", System.getProperty("fake.fileFixer.fixedBy"), "the real file fixer did the work");
            game.applyFileFixers(standIn);
            assertEquals("4800", System.getProperty("fake.fileFixer.appliedBy"));
            assertEquals(1, builds());
        }
    }

    @Test
    void openingACurrentWorldNeedsNothingBuilt() throws Exception {
        try (Game game = Game.start()) {
            Dynamic<JsonElement> level = levelData(5000);
            assertEquals(level.getValue(), game.fix(game.fileFixer(), level).getValue(), "its level data comes back as it is");
            assertNull(System.getProperty("fake.fileFixer.fixedBy"), "no files to fix");
            game.fix(game.fileFixer(), levelData(5100));
            assertEquals(0, builds(), "nor for a world from a newer version");
        }
    }

    @Test
    void openingAnOlderWorldBuildsTheRealFileFixer() throws Exception {
        try (Game game = Game.start()) {
            Dynamic<?> upgraded = game.fix(game.fileFixer(), levelData(4700));
            assertEquals("4800", System.getProperty("fake.fileFixer.fixedBy"));
            assertEquals(1, builds());
            assertEquals(levelData(4700).getValue(), upgraded.getValue(), "vanilla's fixer upgraded its level data");
            game.fix(game.fileFixer(), levelData(4000));
            assertEquals(1, builds());
        }
    }

    @Test
    void schemaLookupsBuildVanillasFixer() throws Exception {
        try (Game game = Game.start()) {
            assertEquals(50000, game.dataFixer().getSchema(50000).getVersionKey());
            assertEquals(1, builds());
        }
    }

    @Test
    void theSwitchBuildsAtStartupLikeVanilla() throws Exception {
        System.setProperty("quench.lazyDataFixers", "false");
        try (Game game = Game.start()) {
            game.dataFixer();
            assertEquals(1, builds());
            assertFalse(game.requiresFileFixing(game.fileFixer(), 5000));
            assertTrue(game.requiresFileFixing(game.fileFixer(), 4700));
        }
    }
}
