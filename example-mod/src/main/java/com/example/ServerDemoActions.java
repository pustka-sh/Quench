package com.example;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import sh.pustka.quench.api.block.QBlock;
import sh.pustka.quench.api.block.QProperty;
import sh.pustka.quench.api.entity.QHand;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.item.QItem;
import sh.pustka.quench.api.item.QItemStack;
import sh.pustka.quench.api.world.QDirection;
import sh.pustka.quench.api.world.QPos;
import sh.pustka.quench.api.world.QServerWorld;

/**
 * What the demos do on the server that the API can't yet, through Minecraft's own classes. They're
 * apart from {@link DemoActions}, which uses the client's classes: a dedicated server doesn't have
 * those, so it can't load that class at all.
 */
final class ServerDemoActions {
    private ServerDemoActions() {
    }

    /** Runs {@code /quench profile 3} on the player's server, as an operator would; its report goes to the server's log. */
    static void profile(QPlayer player) {
        MinecraftServer server = ((ServerPlayer) player).level().getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "quench profile 3");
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

    /**
     * For {@code -Dexamplemod.demo=food}: the player comes in hungry and hurt, as after a fight,
     * holding cooked beef. Quench's API reads food and health but doesn't set them.
     */
    static void makeHungry(QPlayer player) {
        ServerPlayer vanilla = (ServerPlayer) player;
        vanilla.getFoodData().setFoodLevel(12);
        vanilla.getFoodData().setSaturation(2.0F);
        vanilla.getFoodData().addExhaustion(1.5F);
        vanilla.setHealth(11.0F);
        player.setItemInHand(QHand.MAIN_HAND, QItemStack.of(QItem.of("minecraft:cooked_beef"), 16));
        ExampleMod.LOGGER.info("Demo: {} comes in hungry and hurt, holding cooked beef: food {}, saturation {}, exhaustion {}, health {}",
                player.name(), player.foodLevel(), player.saturation(), player.exhaustion(), player.health());
    }
}
