package com.example;

import net.minecraft.SharedConstants;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sh.pustka.quench.api.ModInitializer;
import sh.pustka.quench.api.Quench;
import sh.pustka.quench.api.block.QBlock;
import sh.pustka.quench.api.block.QBlockState;
import sh.pustka.quench.api.block.QProperty;
import sh.pustka.quench.api.world.QDirection;
import sh.pustka.quench.api.world.QPos;

/** Runs on both the client and the server, just before Minecraft's registries freeze. */
public final class ExampleMod implements ModInitializer {
    public static final Logger LOGGER = LoggerFactory.getLogger("Example Mod");

    public static Block rubyBlock;

    /**
     * Crashes on purpose where asked, so Quench's crash reports can be tried out:
     * {@code -Dexamplemod.crash=init}, {@code title} or {@code server}.
     */
    public static void crashIfAsked(String where) {
        if (where.equals(System.getProperty("examplemod.crash"))) {
            throw new IllegalStateException("Example Mod was asked to crash here (-Dexamplemod.crash=" + where + ")");
        }
    }

    @Override
    public void onInitialize() {
        crashIfAsked("init");
        // Vanilla classes are unobfuscated in 26.x, so mods can use them by their real names
        LOGGER.info("Hello from Example Mod on Minecraft {}!", SharedConstants.getCurrentVersion().name());

        // Registered straight into vanilla's registries, which is still possible at this point.
        // Quench's own registration API comes later; this mod is tied to this Minecraft version.
        ResourceKey<Block> blockKey = ResourceKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath("examplemod", "ruby_block"));
        rubyBlock = Registry.register(BuiltInRegistries.BLOCK, blockKey,
                new Block(BlockBehaviour.Properties.of().setId(blockKey).strength(3.0F, 6.0F)));

        ResourceKey<Item> itemKey = ResourceKey.create(Registries.ITEM, blockKey.identifier());
        BlockItem item = Registry.register(BuiltInRegistries.ITEM, itemKey,
                new BlockItem(rubyBlock, new Item.Properties().setId(itemKey).useBlockDescriptionPrefix()));
        item.registerBlocks(Item.BY_BLOCK, item);
        LOGGER.info("Registered examplemod:ruby_block");

        ResourceKey<EntityType<?>> markerKey = ResourceKey.create(Registries.ENTITY_TYPE, Identifier.fromNamespaceAndPath("examplemod", "ruby_marker"));
        Registry.register(BuiltInRegistries.ENTITY_TYPE, markerKey,
                EntityType.Builder.<RubyMarker>of(RubyMarker::new, MobCategory.MISC).sized(0.5F, 0.5F).clientTrackingRange(0).build(markerKey));
        LOGGER.info("Registered examplemod:ruby_marker");

        useQuenchsApi();
    }

    /**
     * The same kind of lookups through Quench's API, which names none of Minecraft's classes, so code
     * like this keeps working on the next Minecraft release without a rebuild.
     */
    private static void useQuenchsApi() {
        QBlock ruby = QBlock.of("examplemod:ruby_block");
        LOGGER.info("Quench API {} on Minecraft {}: {} takes {} to break, places from {}, and stops explosions up to {}",
                Quench.API_VERSION, Quench.minecraftVersion(), ruby.id(), ruby.hardness(), ruby.item().id(), ruby.blastResistance());

        QBlockState lamp = QBlock.of("minecraft:redstone_lamp").defaultState();
        QProperty<?> lit = QProperty.of(lamp.block(), "lit").orElseThrow();
        QBlockState stairs = QBlock.of("minecraft:oak_stairs").defaultState();
        QProperty<?> facing = QProperty.of(stairs.block(), "facing").orElseThrow();
        LOGGER.info("A redstone lamp's lit is {}, then {} once cycled; stairs face {} of {}",
                lamp.get(lit), lamp.cycle(lit).get(lit), stairs.get(facing), facing.values());

        // Item stacks have to wait: Minecraft gives items their details just after main entrypoints
        QPos pos = QPos.of(1, 64, 1).above().relative(QDirection.EAST, 2);
        LOGGER.info("One up and two east of (1, 64, 1) is ({}, {}, {}); {} {} loaded on the {}", pos.x(), pos.y(), pos.z(),
                Quench.mods().size(), Quench.mods().size() == 1 ? "mod" : "mods", Quench.side());
    }
}
