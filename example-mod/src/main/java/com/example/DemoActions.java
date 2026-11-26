package com.example;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import sh.pustka.quench.api.block.QBlock;
import sh.pustka.quench.api.block.QProperty;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.world.QDirection;
import sh.pustka.quench.api.world.QPos;
import sh.pustka.quench.api.world.QServerWorld;
import sh.pustka.quench.api.world.QWorld;

/**
 * What {@code -Dexamplemod.demo=events} does that the API can't yet: using a block as a player's
 * right-click would, and reading the creative menu's tabs. These use Minecraft's own classes; Quench's
 * API objects are Minecraft's, so they cast straight to them.
 */
final class DemoActions {
    private DemoActions() {
    }

    /** Places a ruby lamp beside the player and uses it as their right-click would, which runs its RubyLamp behavior. */
    static void useLamp(QPlayer player, QServerWorld world) {
        QPos pos = player.blockPos().relative(QDirection.WEST, 2);
        world.setBlockState(pos, QBlock.of("examplemod:ruby_lamp").defaultState());
        QProperty<?> lit = QProperty.of(world.blockState(pos).block(), "lit").orElseThrow();
        Object before = world.blockState(pos).get(lit);
        BlockPos blockPos = (BlockPos) pos;
        ((BlockState) world.blockState(pos)).useWithoutItem((Level) world, (Player) player,
                new BlockHitResult(Vec3.atCenterOf(blockPos), Direction.UP, blockPos, false));
        ExampleMod.LOGGER.info("Demo: {} used a ruby lamp: lit was {}, now {}, giving off light {}", player.name(), before,
                world.blockState(pos).get(lit), world.blockState(pos).lightEmission());
    }

    /** Builds the creative menu's tabs, as opening it would, and shows where the example mod's items went. */
    static void creativeTabs(QWorld world) {
        Level level = (Level) world;
        CreativeModeTabs.tryRebuildTabContents(level.enabledFeatures(), true, level.registryAccess());
        for (String[] place : new String[][] {{"building_blocks", "examplemod:ruby_block"}, {"redstone_blocks", "examplemod:ruby_lamp"}}) {
            CreativeModeTab tab = BuiltInRegistries.CREATIVE_MODE_TAB.getValue(Identifier.withDefaultNamespace(place[0]));
            List<String> items = new ArrayList<>();
            for (ItemStack stack : tab.getDisplayItems()) {
                items.add(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
            }
            int at = items.indexOf(place[1]);
            ExampleMod.LOGGER.info("Demo: in the creative tab {}, {} is item {} of {}, after {}", place[0], place[1], at + 1, items.size(),
                    at > 0 ? items.get(at - 1) : "nothing");
        }
    }
}
