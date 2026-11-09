package sh.pustka.quench.launch.mixin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import sh.pustka.quench.launch.GameAccess;

/** Mixin's resource lookups go straight to a mod's own config, and search for a missing file only once. */
class QuenchMixinServiceTest {

    @TempDir
    Path root;

    @Test
    void configsComeFromTheirModAndMissingFilesAreLookedForOnce() throws Exception {
        Path first = Files.createDirectories(root.resolve("first"));
        Path mod = Files.createDirectories(root.resolve("mod"));
        Files.writeString(first.resolve("mod.mixins.json"), "an earlier jar's");
        Files.writeString(mod.resolve("mod.mixins.json"), "the mod's own");
        AtomicInteger lookups = new AtomicInteger();
        try (URLClassLoader loader = new URLClassLoader(new URL[] {first.toUri().toURL(), mod.toUri().toURL()}, null) {
            @Override
            public InputStream getResourceAsStream(String name) {
                lookups.incrementAndGet();
                return super.getResourceAsStream(name);
            }
        }) {
            QuenchMixinService.gameLoader = loader;
            QuenchMixinService.game = new FolderAccess();
            QuenchMixinService.configs = Map.of("mod.mixins.json", List.of(mod));
            QuenchMixinService service = new QuenchMixinService();

            assertEquals("the mod's own", read(service, "mod.mixins.json"));
            assertEquals(0, lookups.get(), "a mod's config isn't searched for");
            assertNull(service.getResourceAsStream("mixin.refmap.json"));
            assertNull(service.getResourceAsStream("mixin.refmap.json"));
            assertEquals(1, lookups.get(), "a missing file is searched for once");

            Files.writeString(first.resolve("other.json"), "found the usual way");
            assertEquals("found the usual way", read(service, "other.json"));
            assertEquals(2, lookups.get());
        }
    }

    private static String read(QuenchMixinService service, String name) throws IOException {
        try (InputStream in = service.getResourceAsStream(name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** The loader's reads, for folders only, as a test needs them. */
    private static final class FolderAccess implements GameAccess {
        @Override
        public boolean hasLoaded(String className) {
            return false;
        }

        @Override
        public byte[] originalBytes(String className) {
            return null;
        }

        @Override
        public InputStream open(Path source, String name) throws IOException {
            Path file = source.resolve(name);
            return Files.isRegularFile(file) ? Files.newInputStream(file) : null;
        }
    }
}
