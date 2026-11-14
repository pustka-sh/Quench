package sh.pustka.quench.impl.client;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Arrays;
import java.util.function.IntFunction;

import it.unimi.dsi.fastutil.bytes.ByteArrayList;
import it.unimi.dsi.fastutil.ints.Int2ObjectAVLTreeMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectSortedMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import net.minecraft.client.gui.font.CodepointMap;
import net.minecraft.client.gui.font.providers.UnihexProvider;

/**
 * Unifont's glyphs, packed into a few arrays. Minecraft's fallback font draws any character the
 * other fonts lack from unifont, 136,000 glyphs of 16 rows each, and vanilla keeps each one as a
 * glyph record, a row record and an array: 96 bytes for 32 bytes of pixels, 12 MB in all, though a
 * game draws a few hundred of them. Quench's patch hands the map {@code UnihexProvider} keeps to
 * {@link #compact} as the provider is made, and keeps this instead: every glyph's rows back to
 * back in one array, about 5 MB.
 *
 * <p>The provider looks glyphs up through the map as before. Each lookup builds the glyph vanilla
 * would have, with rows read from the packed array; fonts keep the glyphs they draw. A glyph is
 * packed only if every row reads back exactly as vanilla's did; any other is kept as it was.
 */
public final class CompactGlyphs extends CodepointMap<Object> {
    private static final int GLYPH_HEIGHT = 16;
    private static final MethodHandle NEW_GLYPH;
    private static final MethodHandle CONTENTS;
    private static final MethodHandle LEFT;
    private static final MethodHandle RIGHT;

    static {
        try {
            Class<?> glyph = Class.forName("net.minecraft.client.gui.font.providers.UnihexProvider$Glyph", false, CompactGlyphs.class.getClassLoader());
            MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(glyph, MethodHandles.lookup());
            NEW_GLYPH = lookup.findConstructor(glyph, MethodType.methodType(void.class, UnihexProvider.LineData.class, int.class, int.class))
                    .asType(MethodType.methodType(Object.class, UnihexProvider.LineData.class, int.class, int.class));
            CONTENTS = lookup.findVirtual(glyph, "contents", MethodType.methodType(UnihexProvider.LineData.class))
                    .asType(MethodType.methodType(UnihexProvider.LineData.class, Object.class));
            LEFT = lookup.findVirtual(glyph, "left", MethodType.methodType(int.class)).asType(MethodType.methodType(int.class, Object.class));
            RIGHT = lookup.findVirtual(glyph, "right", MethodType.methodType(int.class)).asType(MethodType.methodType(int.class, Object.class));
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    /** Packed glyphs' codepoints, in order, and for each its first row's place in {@link #rows}, its width in bits and its bounds. */
    private final int[] codepoints;
    private final int[] offsets;
    private final byte[] bitWidths;
    private final byte[] lefts;
    private final byte[] rights;
    /** Every packed glyph's 16 rows back to back, each the top 1, 2 or 4 bytes of what vanilla's row returns. */
    private final byte[] rows;
    /** Glyphs whose rows didn't read back exactly, as vanilla made them. */
    private final Int2ObjectSortedMap<Object> unpacked;

    private CompactGlyphs(int[] codepoints, int[] offsets, byte[] bitWidths, byte[] lefts, byte[] rights, byte[] rows,
            Int2ObjectSortedMap<Object> unpacked) {
        super(Object[]::new, Object[][]::new);
        this.codepoints = codepoints;
        this.offsets = offsets;
        this.bitWidths = bitWidths;
        this.lefts = lefts;
        this.rights = rights;
        this.rows = rows;
        this.unpacked = unpacked;
    }

    /** Replaces the glyph map {@code UnihexProvider}'s constructor stores. */
    public static CodepointMap<?> compact(CodepointMap<?> glyphs) {
        IntArrayList codepoints = new IntArrayList();
        IntArrayList offsets = new IntArrayList();
        ByteArrayList bitWidths = new ByteArrayList();
        ByteArrayList lefts = new ByteArrayList();
        ByteArrayList rights = new ByteArrayList();
        ByteArrayList rows = new ByteArrayList();
        Int2ObjectSortedMap<Object> unpacked = new Int2ObjectAVLTreeMap<>();
        @SuppressWarnings("unchecked")
        CodepointMap<Object> all = (CodepointMap<Object>) glyphs;
        // In order of codepoint, so the packed codepoints are sorted
        all.forEach((codepoint, glyph) -> {
            try {
                UnihexProvider.LineData contents = (UnihexProvider.LineData) CONTENTS.invokeExact(glyph);
                int left = (int) LEFT.invokeExact(glyph);
                int right = (int) RIGHT.invokeExact(glyph);
                int bitWidth = contents.bitWidth();
                int bytes = bytesPerRow(bitWidth);
                if (!fits(left) || !fits(right) || !fits(bitWidth) || !packsExactly(contents, bytes)) {
                    unpacked.put(codepoint, glyph);
                    return;
                }
                codepoints.add(codepoint);
                offsets.add(rows.size());
                bitWidths.add((byte) bitWidth);
                lefts.add((byte) left);
                rights.add((byte) right);
                for (int row = 0; row < GLYPH_HEIGHT; row++) {
                    int line = contents.line(row);
                    for (int i = 0; i < bytes; i++) {
                        rows.add((byte) (line >>> (24 - 8 * i)));
                    }
                }
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable e) {
                throw new IllegalStateException(e);
            }
        });
        return new CompactGlyphs(codepoints.toIntArray(), offsets.toIntArray(), bitWidths.toByteArray(), lefts.toByteArray(),
                rights.toByteArray(), rows.toByteArray(), unpacked);
    }

    /** Bytes kept for each row: the top byte of an 8-pixel row, two of a 16-pixel one, all four otherwise. */
    private static int bytesPerRow(int bitWidth) {
        return bitWidth == 8 ? 1 : bitWidth == 16 ? 2 : 4;
    }

    private static boolean fits(int value) {
        return value >= 0 && value <= Byte.MAX_VALUE;
    }

    /** True if every row is all in its top bytes, so reading them back gives the row exactly. */
    private static boolean packsExactly(UnihexProvider.LineData contents, int bytes) {
        int kept = bytes == 4 ? -1 : -1 << (32 - 8 * bytes);
        for (int row = 0; row < GLYPH_HEIGHT; row++) {
            if ((contents.line(row) & ~kept) != 0) {
                return false;
            }
        }
        return true;
    }

    @Override
    public Object get(int codepoint) {
        int index = Arrays.binarySearch(codepoints, codepoint);
        if (index < 0) {
            return unpacked.get(codepoint);
        }
        try {
            return (Object) NEW_GLYPH.invokeExact((UnihexProvider.LineData) new PackedRows(rows, offsets[index], bitWidths[index]),
                    (int) lefts[index], (int) rights[index]);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void forEach(Output<Object> output) {
        int unpackedLeft = unpacked.size();
        int[] others = unpacked.keySet().toIntArray();
        int other = 0;
        for (int index = 0; index < codepoints.length; index++) {
            while (other < unpackedLeft && others[other] < codepoints[index]) {
                output.accept(others[other], unpacked.get(others[other]));
                other++;
            }
            output.accept(codepoints[index], get(codepoints[index]));
        }
        for (; other < unpackedLeft; other++) {
            output.accept(others[other], unpacked.get(others[other]));
        }
    }

    @Override
    public IntSet keySet() {
        IntOpenHashSet keys = new IntOpenHashSet(codepoints);
        keys.addAll(unpacked.keySet());
        return keys;
    }

    @Override
    public Object put(int codepoint, Object glyph) {
        throw unchanging();
    }

    @Override
    public Object computeIfAbsent(int codepoint, IntFunction<Object> glyph) {
        throw unchanging();
    }

    @Override
    public Object remove(int codepoint) {
        throw unchanging();
    }

    @Override
    public void clear() {
        throw unchanging();
    }

    private static UnsupportedOperationException unchanging() {
        return new UnsupportedOperationException("Unifont's glyphs don't change once loaded");
    }

    /**
     * One glyph's rows in the packed array, read back the way vanilla's row records give them:
     * each row's pixels in the top bits of an int. As a record, two lookups of the same glyph are equal.
     */
    record PackedRows(byte[] rows, int offset, int width) implements UnihexProvider.LineData {
        @Override
        public int line(int row) {
            int bytes = bytesPerRow(width);
            int at = offset + row * bytes;
            int line = 0;
            for (int i = 0; i < bytes; i++) {
                line |= (rows[at + i] & 0xFF) << (24 - 8 * i);
            }
            return line;
        }

        @Override
        public int bitWidth() {
            return width;
        }
    }
}
