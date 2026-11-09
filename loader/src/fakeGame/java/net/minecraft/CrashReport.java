package net.minecraft;

/**
 * Like vanilla's warm-up for crash reports. Here it notes the thread it ran on, and whether
 * Quench's code was on the stack, where Quench's crash blame would see it in the report.
 */
public class CrashReport {
    public static void preload() {
        boolean fromQuench = StackWalker.getInstance()
                .walk(frames -> frames.anyMatch(frame -> frame.getClassName().startsWith("sh.pustka.quench.impl.")));
        System.setProperty("fake.crash.preload.fromQuench", Boolean.toString(fromQuench));
        System.setProperty("fake.crash.preload.thread", Thread.currentThread().getName());
    }
}
