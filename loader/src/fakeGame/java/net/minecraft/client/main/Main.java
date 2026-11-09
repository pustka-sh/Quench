package net.minecraft.client.main;

import com.mojang.blaze3d.platform.NativeLibrariesBootstrap;

import net.minecraft.CrashReport;
import net.minecraft.client.ClientBootstrap;
import net.minecraft.client.ClientBrandRetriever;
import net.minecraft.server.Bootstrap;

/**
 * Fake game entry: loads native libraries, warms up crash reports and bootstraps in vanilla's
 * order, then records which class loader ran it and what brand it saw.
 */
public class Main {
    public static void main(String[] args) throws Exception {
        NativeLibrariesBootstrap.loadLibraries();
        CrashReport.preload();
        Bootstrap.bootStrap();
        ClientBootstrap.bootstrap();
        System.setProperty("fake.main.loader", Main.class.getClassLoader().getName());
        System.setProperty("fake.main.brand", ClientBrandRetriever.getClientModName());
        System.setProperty("fake.main.args", String.join(" ", args));
    }
}
