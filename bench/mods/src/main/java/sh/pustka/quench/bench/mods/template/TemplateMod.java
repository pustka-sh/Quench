package sh.pustka.quench.bench.mods.template;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Locale;
import java.util.Properties;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;

import sh.pustka.quench.api.ModInitializer;

/**
 * The template every generated mod is a copy of, under its own package. Its mod id is the last
 * part of that package, and how much it adds comes from {@code counts.properties} beside it:
 * blocks, each with its item, plain items, and feature classes it loads as it starts, as a real
 * mod loads its registries, handlers and config.
 */
public final class TemplateMod implements ModInitializer {
    public static final String MOD_ID = TemplateMod.class.getPackageName().substring(TemplateMod.class.getPackageName().lastIndexOf('.') + 1);
    /** Counts the Mixin handlers' calls, so they do something. */
    public static long hooks;

    @Override
    public void onInitialize() {
        Properties counts = counts();
        int blocks = Integer.parseInt(counts.getProperty("blocks"));
        int items = Integer.parseInt(counts.getProperty("items"));
        int features = Integer.parseInt(counts.getProperty("features"));
        for (int i = 0; i < blocks; i++) {
            ResourceKey<Block> blockKey = ResourceKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath(MOD_ID, name("block", i)));
            Block block = Registry.register(BuiltInRegistries.BLOCK, blockKey, new Block(BlockBehaviour.Properties.of().setId(blockKey).strength(1.5F, 6.0F)));
            ResourceKey<Item> itemKey = ResourceKey.create(Registries.ITEM, blockKey.identifier());
            BlockItem item = Registry.register(BuiltInRegistries.ITEM, itemKey, new BlockItem(block, new Item.Properties().setId(itemKey).useBlockDescriptionPrefix()));
            item.registerBlocks(Item.BY_BLOCK, item);
        }
        for (int i = 0; i < items; i++) {
            ResourceKey<Item> itemKey = ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath(MOD_ID, name("item", i)));
            Registry.register(BuiltInRegistries.ITEM, itemKey, new Item(new Item.Properties().setId(itemKey)));
        }
        try {
            for (int i = 0; i < features; i++) {
                Class.forName(TemplateMod.class.getPackageName() + ".Feature" + String.format(Locale.ROOT, "%02d", i)).getMethod("init").invoke(null);
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(MOD_ID + " couldn't load its feature classes", e);
        }
    }

    static String name(String kind, int index) {
        return kind + "_" + String.format(Locale.ROOT, "%02d", index);
    }

    private static Properties counts() {
        try (InputStream in = TemplateMod.class.getResourceAsStream("counts.properties")) {
            Properties counts = new Properties();
            counts.load(in);
            return counts;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
