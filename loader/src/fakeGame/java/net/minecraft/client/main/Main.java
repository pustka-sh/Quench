package net.minecraft.client.main;

import net.minecraft.client.ClientBrandRetriever;

/** Fake game entry: records which class loader ran it and what brand it saw. */
public class Main {
    public static void main(String[] args) {
        System.setProperty("fake.main.loader", Main.class.getClassLoader().getName());
        System.setProperty("fake.main.brand", ClientBrandRetriever.getClientModName());
        System.setProperty("fake.main.args", String.join(" ", args));
    }
}
