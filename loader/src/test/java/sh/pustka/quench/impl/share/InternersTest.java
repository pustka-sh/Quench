package sh.pustka.quench.impl.share;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import sh.pustka.quench.api.share.Interner;
import sh.pustka.quench.api.share.SharedData;

class InternersTest {
    record Shape(int width, int height) {
    }

    @Test
    void equalValuesShareTheFirstCopy() {
        Interner<Shape> shapes = SharedData.strongInterner();
        Shape first = new Shape(2, 3);
        Shape second = new Shape(2, 3);

        assertSame(first, shapes.intern(first));
        assertSame(first, shapes.intern(second));
        assertSame(first, shapes.intern(first));
        assertEquals(1, shapes.size());
        assertEquals(1, shapes.duplicates(), "only a different copy counts as a duplicate");
    }

    @Test
    void aWeakInternerForgetsWhatNothingElseUses() throws InterruptedException {
        Interner<Shape> shapes = SharedData.weakInterner();
        Shape kept = shapes.intern(new Shape(1, 1));
        for (int i = 0; i < 1000; i++) {
            shapes.intern(new Shape(i + 2, i));
        }
        assertSame(kept, shapes.intern(new Shape(1, 1)));

        for (int attempt = 0; attempt < 50 && shapes.size() > 1; attempt++) {
            System.gc();
            Thread.sleep(20);
        }

        assertEquals(1, shapes.size(), "only the shape the test still holds is left");
        assertSame(kept, shapes.intern(new Shape(1, 1)));
    }

    @Test
    void listsMapsAndStringsAreSharedAcrossEveryone() {
        List<String> list = SharedData.list(new ArrayList<>(List.of("a", "b")));

        assertSame(list, SharedData.list(List.of("a", "b")));
        assertNotSame(list, SharedData.list(List.of("b", "a")));
        assertThrows(UnsupportedOperationException.class, () -> list.add("c"));
        assertSame(SharedData.map(Map.of("k", 1)), SharedData.map(Map.of("k", 1)));
        String text = new String(new char[] {'h', 'i'});
        assertSame(SharedData.string("hi"), SharedData.string(text));
    }

    @Test
    void theMemoryReportListsEachInterner() {
        Interner<Shape> shapes = SharedData.strongInterner();
        shapes.intern(new Shape(5, 5));
        shapes.intern(new Shape(5, 5));

        assertTrue(Interners.reports().contains(new Interners.Report("unknown", "strong", 1, 1)), Interners.reports()::toString);
    }
}
