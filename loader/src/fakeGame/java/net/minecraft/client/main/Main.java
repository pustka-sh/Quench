package net.minecraft.client.main;

import net.minecraft.client.ClientBrandRetriever;
import net.minecraft.server.Bootstrap;

/** Fake game entry: bootstraps like vanilla, then records which class loader ran it and what brand it saw. */
public class Main {
    public static void main(String[] args) {
        Bootstrap.bootStrap();
        System.setProperty("fake.main.loader", Main.class.getClassLoader().getName());
        System.setProperty("fake.main.brand", ClientBrandRetriever.getClientModName());
        System.setProperty("fake.main.args", String.join(" ", args));
    }
}
