package net.minecraft.util;

public class Util {
    /** Like the client's clock, which counts from when its window system started; fake.util.millis fixes its reading. */
    public static long getMillis() {
        String fixed = System.getProperty("fake.util.millis");
        return fixed != null ? Long.parseLong(fixed) : System.nanoTime() / 1_000_000L;
    }
}
