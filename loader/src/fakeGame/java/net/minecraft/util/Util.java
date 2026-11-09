package net.minecraft.util;

public class Util {
    public static long getMillis() {
        return System.nanoTime() / 1_000_000L;
    }
}
