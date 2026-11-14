package sh.pustka.quench.launch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.lang.reflect.RecordComponent;
import java.net.URL;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Unifont's glyphs, packed, read back exactly as vanilla's: every row, width and bound. */
class CompactGlyphsTest {
    private static final int[] CODEPOINTS = {0x20, 0x41, 0xE9, 0x3A9, 0x4E00, 0x4E01, 0xFFFD, 0x1F600, 0x20000, 0x10FFFD};
    /** The glyph that can't be packed: 32 pixels of rows calling themselves 16 wide. */
    private static final int ODD = 0x2603;
    private static URL fakeGame;
    private static URL loaderClasses;

    @BeforeAll
    static void locateJars() throws Exception {
        fakeGame = Path.of(System.getProperty("quench.test.fakeGame")).toUri().toURL();
        loaderClasses = Launch.class.getProtectionDomain().getCodeSource().getLocation();
    }

    @BeforeEach
    void setVersion() {
        System.setProperty("quench.version", "test");
    }

    @AfterEach
    void clearSwitch() {
        System.clearProperty("quench.compactGlyphs");
    }

    private static GameClassLoader loader() {
        return new GameClassLoader(new URL[] {fakeGame, loaderClasses}, CompactGlyphsTest.class.getClassLoader(), GamePatches.client());
    }

    /** Glyphs of every width with random rows, one row all set and one empty, across several blocks of codepoints, plus the odd one. */
    private static List<String> hexLines() {
        Random random = new Random(263);
        List<String> lines = new ArrayList<>();
        int[] digitsPerRow = {2, 4, 6, 8};
        for (int i = 0; i < CODEPOINTS.length; i++) {
            int digits = digitsPerRow[i % digitsPerRow.length];
            StringBuilder rows = new StringBuilder();
            for (int row = 0; row < 16; row++) {
                byte[] bytes = new byte[digits / 2];
                if (row == 3) {
                    Arrays.fill(bytes, (byte) 0xFF);
                } else if (row != 7) {
                    random.nextBytes(bytes);
                }
                rows.append(HexFormat.of().formatHex(bytes));
            }
            lines.add(String.format("%04X:%s;%d,%d", CODEPOINTS[i], rows, i % 3, digits * 4 - i % 2));
        }
        lines.add(String.format("%04X!:%s;1,15", ODD, "0123456789ABCDEF".repeat(8)));
        return lines;
    }

    private static Object provider(ClassLoader loader, List<String> hex) throws Exception {
        return loader.loadClass("net.minecraft.client.gui.font.providers.UnihexProvider").getMethod("fromHex", List.class).invoke(null, hex);
    }

    private static Object storedMap(Object provider) throws Exception {
        Field glyphs = provider.getClass().getDeclaredField("glyphs");
        glyphs.setAccessible(true);
        return glyphs.get(provider);
    }

    private static Object glyph(Object provider, int codepoint) throws Exception {
        return provider.getClass().getMethod("getGlyph", int.class).invoke(provider, codepoint);
    }

    @SuppressWarnings("unchecked")
    private static Set<Integer> supported(Object provider) throws Exception {
        return new TreeSet<>((Set<Integer>) provider.getClass().getMethod("getSupportedGlyphs").invoke(provider));
    }

    /** A glyph as numbers: its two bounds, its 16 rows and its width in bits. */
    private static List<Integer> describe(Object glyph) throws Exception {
        List<Integer> values = new ArrayList<>();
        Object contents = null;
        for (RecordComponent component : glyph.getClass().getRecordComponents()) {
            Method accessor = component.getAccessor();
            accessor.setAccessible(true);
            Object value = accessor.invoke(glyph);
            if (component.getName().equals("contents")) {
                contents = value;
            } else {
                values.add((Integer) value);
            }
        }
        Class<?> lineData = glyph.getClass().getClassLoader().loadClass("net.minecraft.client.gui.font.providers.UnihexProvider$LineData");
        Method line = lineData.getMethod("line", int.class);
        for (int row = 0; row < 16; row++) {
            values.add((Integer) line.invoke(contents, row));
        }
        values.add((Integer) lineData.getMethod("bitWidth").invoke(contents));
        return values;
    }

    @Test
    void packedGlyphsReadBackLikeVanillas() throws Exception {
        List<String> hex = hexLines();
        try (GameClassLoader packedLoader = loader()) {
            Object packed = provider(packedLoader, hex);
            System.setProperty("quench.compactGlyphs", "false");
            try (GameClassLoader vanillaLoader = loader()) {
                Object vanilla = provider(vanillaLoader, hex);
                assertTrue(storedMap(packed).getClass().getName().endsWith("CompactGlyphs"), "the provider keeps the packed map");
                assertEquals("net.minecraft.client.gui.font.CodepointMap", storedMap(vanilla).getClass().getName(), "with the switch off, vanilla's");

                assertEquals(supported(vanilla), supported(packed));
                assertEquals(CODEPOINTS.length + 1, supported(packed).size());
                for (int codepoint : supported(vanilla)) {
                    assertEquals(describe(glyph(vanilla, codepoint)), describe(glyph(packed, codepoint)), "glyph " + Integer.toHexString(codepoint));
                    assertEquals(glyph(packed, codepoint), glyph(packed, codepoint), "two lookups of a glyph are equal");
                }
                assertNull(glyph(packed, 0x42), "a character the font doesn't have");
            }
        }
    }

    @Test
    void theOddGlyphIsKeptAsItWas() throws Exception {
        try (GameClassLoader loader = loader()) {
            Object provider = provider(loader, hexLines());
            Object odd = glyph(provider, ODD);
            assertSame(odd, glyph(provider, ODD), "kept as the provider made it, not rebuilt");
            assertTrue(glyph(provider, 0x41) != glyph(provider, 0x41), "a packed glyph is rebuilt for each lookup");
        }
    }

    @Test
    void theMapListsGlyphsInOrderAndDoesntChange() throws Exception {
        try (GameClassLoader loader = loader()) {
            Object map = storedMap(provider(loader, hexLines()));
            List<Integer> listed = new ArrayList<>();
            Class<?> output = loader.loadClass("net.minecraft.client.gui.font.CodepointMap$Output");
            Object collector = Proxy.newProxyInstance(loader, new Class<?>[] {output}, (proxy, method, arguments) -> {
                if (method.getName().equals("accept")) {
                    listed.add((Integer) arguments[0]);
                }
                return null;
            });
            map.getClass().getMethod("forEach", output).invoke(map, collector);
            assertEquals(new ArrayList<>(supported(provider(loader, hexLines()))), listed,
                    "every glyph, the odd one too, in order of codepoint");

            Method put = map.getClass().getMethod("put", int.class, Object.class);
            InvocationTargetException thrown = assertThrows(InvocationTargetException.class, () -> put.invoke(map, 0x42, null));
            assertTrue(thrown.getCause() instanceof UnsupportedOperationException);
        }
    }
}
