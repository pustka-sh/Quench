package net.minecraft.client.gui.font;

import java.util.Arrays;
import java.util.function.IntFunction;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;

/** Vanilla's map from codepoints to glyphs, in blocks of 256 codepoints. */
public class CodepointMap<T> {
    private static final int BLOCK_BITS = 8;
    private static final int BLOCK_SIZE = 256;
    private static final int BLOCK_COUNT = (0x10FFFF >> BLOCK_BITS) + 1;
    private final T[] empty;
    private final T[][] blockMap;
    private final IntFunction<T[]> blockConstructor;

    public CodepointMap(IntFunction<T[]> blockConstructor, IntFunction<T[][]> blockMapConstructor) {
        this.empty = blockConstructor.apply(BLOCK_SIZE);
        this.blockMap = blockMapConstructor.apply(BLOCK_COUNT);
        Arrays.fill(this.blockMap, this.empty);
        this.blockConstructor = blockConstructor;
    }

    public void clear() {
        Arrays.fill(this.blockMap, this.empty);
    }

    public T get(int codepoint) {
        return this.blockMap[codepoint >> BLOCK_BITS][codepoint & (BLOCK_SIZE - 1)];
    }

    public T put(int codepoint, T value) {
        int block = codepoint >> BLOCK_BITS;
        T[] values = this.blockMap[block];
        if (values == this.empty) {
            values = this.blockConstructor.apply(BLOCK_SIZE);
            this.blockMap[block] = values;
        }
        T previous = values[codepoint & (BLOCK_SIZE - 1)];
        values[codepoint & (BLOCK_SIZE - 1)] = value;
        return previous;
    }

    public T computeIfAbsent(int codepoint, IntFunction<T> value) {
        T existing = this.get(codepoint);
        if (existing == null) {
            existing = value.apply(codepoint);
            this.put(codepoint, existing);
        }
        return existing;
    }

    public T remove(int codepoint) {
        T[] values = this.blockMap[codepoint >> BLOCK_BITS];
        if (values == this.empty) {
            return null;
        }
        T previous = values[codepoint & (BLOCK_SIZE - 1)];
        values[codepoint & (BLOCK_SIZE - 1)] = null;
        return previous;
    }

    public void forEach(Output<T> output) {
        for (int block = 0; block < this.blockMap.length; block++) {
            T[] values = this.blockMap[block];
            if (values != this.empty) {
                for (int i = 0; i < values.length; i++) {
                    if (values[i] != null) {
                        output.accept(block << BLOCK_BITS | i, values[i]);
                    }
                }
            }
        }
    }

    public IntSet keySet() {
        IntOpenHashSet keys = new IntOpenHashSet();
        this.forEach((codepoint, value) -> keys.add(codepoint));
        return keys;
    }

    @FunctionalInterface
    public interface Output<T> {
        void accept(int codepoint, T value);
    }
}
