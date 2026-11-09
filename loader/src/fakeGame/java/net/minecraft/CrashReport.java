package net.minecraft;

/** Like vanilla's warm-up for crash reports. Here it notes the thread it ran on. */
public class CrashReport {
    public static void preload() {
        System.setProperty("fake.crash.preload.thread", Thread.currentThread().getName());
    }
}
