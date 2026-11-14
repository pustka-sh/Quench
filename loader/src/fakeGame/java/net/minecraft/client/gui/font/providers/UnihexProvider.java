package net.minecraft.client.gui.font.providers;

import java.util.List;

import it.unimi.dsi.fastutil.ints.IntSet;
import net.minecraft.client.gui.font.CodepointMap;

/**
 * Vanilla's unifont provider as Minecraft 26.3 has it: a map from codepoints to glyphs, each a
 * record of its rows, 8, 16, 24 or 32 pixels wide, and its bounds. The fake reads unifont's hex
 * lines itself, through {@link #fromHex}, instead of from the game's zip.
 */
public class UnihexProvider {
    private static final int GLYPH_HEIGHT = 16;
    private final CodepointMap<Glyph> glyphs;

    private UnihexProvider(CodepointMap<Glyph> glyphs) {
        this.glyphs = glyphs;
    }

    public Object getGlyph(int codepoint) {
        return this.glyphs.get(codepoint);
    }

    public IntSet getSupportedGlyphs() {
        return this.glyphs.keySet();
    }

    /**
     * Glyphs from lines like unifont's: "0041:" then 16 rows of 2, 4, 6 or 8 hex digits each, with
     * each glyph's left and right bounds after a ';'. A '!' before the ':' makes a 32-pixel glyph
     * that calls itself 16 pixels wide, which vanilla's reader never makes: one that can't be packed.
     */
    public static UnihexProvider fromHex(List<String> lines) {
        CodepointMap<Glyph> glyphs = new CodepointMap<>(Glyph[]::new, Glyph[][]::new);
        for (String line : lines) {
            int colon = line.indexOf(':');
            int semicolon = line.indexOf(';');
            boolean odd = line.charAt(colon - 1) == '!';
            int codepoint = Integer.parseInt(line.substring(0, odd ? colon - 1 : colon), 16);
            String hex = line.substring(colon + 1, semicolon);
            String[] bounds = line.substring(semicolon + 1).split(",");
            int digits = hex.length() / GLYPH_HEIGHT;
            LineData contents = switch (digits) {
                case 2 -> {
                    byte[] rows = new byte[GLYPH_HEIGHT];
                    for (int row = 0; row < GLYPH_HEIGHT; row++) {
                        rows[row] = (byte) Integer.parseInt(hex.substring(row * 2, row * 2 + 2), 16);
                    }
                    yield new ByteContents(rows);
                }
                case 4 -> {
                    short[] rows = new short[GLYPH_HEIGHT];
                    for (int row = 0; row < GLYPH_HEIGHT; row++) {
                        rows[row] = (short) Integer.parseInt(hex.substring(row * 4, row * 4 + 4), 16);
                    }
                    yield new ShortContents(rows);
                }
                default -> {
                    int[] rows = new int[GLYPH_HEIGHT];
                    for (int row = 0; row < GLYPH_HEIGHT; row++) {
                        rows[row] = Integer.parseUnsignedInt(hex.substring(row * digits, (row + 1) * digits), 16) << (32 - digits * 4);
                    }
                    yield new IntContents(rows, odd ? 16 : digits * 4);
                }
            };
            glyphs.put(codepoint, new Glyph(contents, Integer.parseInt(bounds[0]), Integer.parseInt(bounds[1])));
        }
        return new UnihexProvider(glyphs);
    }

    record Glyph(LineData contents, int left, int right) {
    }

    public interface LineData {
        int line(int row);

        int bitWidth();

        default int mask() {
            int mask = 0;
            for (int row = 0; row < GLYPH_HEIGHT; row++) {
                mask |= this.line(row);
            }
            return mask;
        }
    }

    record ByteContents(byte[] contents) implements LineData {
        @Override
        public int line(int row) {
            return this.contents[row] << 24;
        }

        @Override
        public int bitWidth() {
            return 8;
        }
    }

    record ShortContents(short[] contents) implements LineData {
        @Override
        public int line(int row) {
            return this.contents[row] << 16;
        }

        @Override
        public int bitWidth() {
            return 16;
        }
    }

    record IntContents(int[] contents, int bitWidth) implements LineData {
        @Override
        public int line(int row) {
            return this.contents[row];
        }
    }
}
