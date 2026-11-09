package net.minecraft.server;

import net.minecraft.CrashReport;

/** Fake dedicated server entry: warms up crash reports, then bootstraps, like vanilla's. */
public class Main {
    public static void main(String[] args) {
        CrashReport.preload();
        Bootstrap.bootStrap();
    }
}
