package sh.pustka.quench.impl.client;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AtlasCacheFileTest {
    @TempDir
    Path folder;

    @Test
    void spritesComeBackAsTheyWereWritten() throws IOException {
        Path file = folder.resolve("minecraft_blocks-abc.atlas");
        byte[] stone = pixels(16 * 16 * 4, 3);
        byte[] water = pixels(16 * 512 * 4, 7);
        AtlasCacheFile.write(file, "key", List.of(
                new AtlasCacheFile.NewSprite("minecraft:block/stone", 16, 16, "RGBA", 16, 16, "", "", Map.of(), stone),
                // An animated sprite: a strip of frames, with its animation and texture metadata
                new AtlasCacheFile.NewSprite("minecraft:block/water_still", 16, 16, "RGBA", 16, 512, "{\"frametime\":2}",
                        "{\"mipmap_strategy\":\"mean\"}", Map.of("gui", "{\"scaling\":{\"type\":\"stretch\"}}"), water)));

        AtlasCacheFile read = AtlasCacheFile.read(file, "key");

        assertEquals(2, read.sprites().size());
        AtlasCacheFile.Sprite first = read.sprites().get(0);
        assertEquals("minecraft:block/stone", first.name());
        assertArrayEquals(stone, Arrays.copyOfRange(read.data(), first.offset(), first.offset() + first.length()));
        AtlasCacheFile.Sprite second = read.sprites().get(1);
        assertEquals(new AtlasCacheFile.Sprite("minecraft:block/water_still", 16, 16, "RGBA", 16, 512, "{\"frametime\":2}",
                "{\"mipmap_strategy\":\"mean\"}", Map.of("gui", "{\"scaling\":{\"type\":\"stretch\"}}"), second.offset(), water.length), second);
        assertArrayEquals(water, Arrays.copyOfRange(read.data(), second.offset(), second.offset() + second.length()));
        try (var leftovers = Files.list(folder)) {
            assertEquals(List.of(file), leftovers.toList(), "no temporary files left behind");
        }
    }

    @Test
    void anEntryForOtherPacksOrAnotherVersionIsNotUsed() throws IOException {
        Path file = folder.resolve("entry.atlas");
        AtlasCacheFile.write(file, "packs-as-they-were", List.of(
                new AtlasCacheFile.NewSprite("minecraft:block/stone", 16, 16, "RGBA", 16, 16, "", "", Map.of(), pixels(1024, 1))));

        assertNull(AtlasCacheFile.read(file, "packs-as-they-are-now"));
        Files.write(file, new byte[] {'Q', 'A', 'T', 'L', 0, 0, 0, 99});
        assertNull(AtlasCacheFile.read(file, "packs-as-they-were"));
    }

    @Test
    void aFileCutShortIsAnError() throws IOException {
        Path file = folder.resolve("entry.atlas");
        AtlasCacheFile.write(file, "key", List.of(
                new AtlasCacheFile.NewSprite("minecraft:block/stone", 16, 16, "RGBA", 16, 16, "", "", Map.of(), pixels(1024, 1))));
        byte[] whole = Files.readAllBytes(file);
        Files.write(file, Arrays.copyOf(whole, whole.length - 100));

        assertThrows(IOException.class, () -> AtlasCacheFile.read(file, "key"));
    }

    private static byte[] pixels(int length, int seed) {
        byte[] pixels = new byte[length];
        for (int i = 0; i < length; i++) {
            pixels[i] = (byte) (i * seed);
        }
        return pixels;
    }
}
