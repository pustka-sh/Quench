package sh.pustka.tongs.sources;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LineMapTest {
    // Vineflower's pairs: original line, decompiled line
    private static final LineMap MAP = LineMap.of(Map.of(
            "net/minecraft/Foo", new int[]{10, 20, 12, 25, 15, 31, 12, 99},
            "net/minecraft/Empty", new int[0]));

    @Test
    void mappedLinesGoWhereTheDecompilerPutThem() {
        assertEquals(20, MAP.map("net/minecraft/Foo", 10));
        assertEquals(25, MAP.map("net/minecraft/Foo", 12), "a line reported twice keeps its first place");
        assertEquals(31, MAP.map("net/minecraft/Foo", 15));
    }

    @Test
    void unreportedLinesGoToTheNextReportedOne() {
        assertEquals(20, MAP.map("net/minecraft/Foo", 3));
        assertEquals(25, MAP.map("net/minecraft/Foo", 11));
        assertEquals(31, MAP.map("net/minecraft/Foo", 40), "past the last reported line");
    }

    @Test
    void nestedClassesShareTheirSourceFilesMap() {
        assertEquals(25, MAP.map("net/minecraft/Foo$Bar", 12));
        assertEquals(31, MAP.map("net/minecraft/Foo$Bar$1", 14));
        assertTrue(MAP.covers("net/minecraft/Foo$Bar"));
        assertEquals("net/minecraft/Foo", LineMap.topLevel("net/minecraft/Foo$Bar$1"));
        assertEquals("Foo", LineMap.topLevel("Foo$1"));
    }

    @Test
    void classesTheMapDoesntCoverKeepTheirLines() {
        assertEquals(7, MAP.map("net/minecraft/Other", 7));
        assertEquals(7, MAP.map("net/minecraft/Empty", 7));
        assertEquals(0, MAP.map("net/minecraft/Foo", 0));
        assertFalse(MAP.covers("net/minecraft/Other"));
    }

    @Test
    void survivesWritingAndReading(@TempDir Path temp) throws IOException {
        Path file = temp.resolve("sub/linemap.txt");
        MAP.write(file);
        LineMap read = LineMap.read(file);

        assertEquals(MAP.classCount(), read.classCount());
        for (int line = 0; line < 50; line++) {
            assertEquals(MAP.map("net/minecraft/Foo$Bar", line), read.map("net/minecraft/Foo$Bar", line), "line " + line);
        }
    }
}
