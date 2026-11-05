package net.minecraft.core.registries;

/** Like vanilla's: creates the registries' contents, then freezes them. */
public class BuiltInRegistries {
    public static void bootStrap() {
        createContents();
        freeze();
    }

    private static void createContents() {
        System.setProperty("fake.registries.created", "true");
    }

    private static void freeze() {
        System.setProperty("fake.registries.frozen", "true");
    }
}
