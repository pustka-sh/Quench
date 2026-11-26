package com.example;

import java.util.HashMap;
import java.util.Map;

import sh.pustka.quench.api.Quench;
import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.block.QBlock;
import sh.pustka.quench.api.event.Listen;
import sh.pustka.quench.api.event.Priority;
import sh.pustka.quench.api.event.client.ClientTickEvent;
import sh.pustka.quench.api.event.client.ClientWorldJoinEvent;
import sh.pustka.quench.api.event.client.ClientWorldLeaveEvent;
import sh.pustka.quench.api.event.entity.EntityDeathEvent;
import sh.pustka.quench.api.event.player.BlockBreakEvent;
import sh.pustka.quench.api.event.player.BlockBrokenEvent;
import sh.pustka.quench.api.event.player.PlayerJoinEvent;
import sh.pustka.quench.api.event.server.ServerStartedEvent;
import sh.pustka.quench.api.event.server.ServerStoppingEvent;
import sh.pustka.quench.api.event.server.ServerTickEvent;
import sh.pustka.quench.api.event.server.WorldTickEvent;
import sh.pustka.quench.api.item.QItem;
import sh.pustka.quench.api.item.QItemStack;
import sh.pustka.quench.api.world.QDirection;
import sh.pustka.quench.api.world.QPos;
import sh.pustka.quench.api.world.QServerWorld;

/**
 * Example Mod's event listeners. Tongs finds the {@code @Listen} methods as the mod builds and lists
 * them in its quench.mod.json, so Quench never looks through the mod's classes for them.
 *
 * <p>{@code -Dexamplemod.demo=events} also makes each player who joins break the block they stand
 * on, so the block events can be tried without playing.
 */
public final class ExampleListeners {
    private static final boolean DEMO = "events".equals(System.getProperty("examplemod.demo"));
    private static final Map<QId, Integer> WORLD_TICKS = new HashMap<>();
    private static QBlock rubyBlock;
    private static int serverTicks;
    private static int clientTicks;

    private ExampleListeners() {
    }

    /** Item stacks can be made from here on: Minecraft gave items their details as the registries froze. */
    @Listen
    static void onServerStarted(ServerStartedEvent event) {
        QItemStack diamonds = QItemStack.of(QItem.of("minecraft:diamond"), 3);
        ExampleMod.LOGGER.info("Example Mod saw the server start: {} dimensions, the first {}; {} x{} stacks to {}; Quench.server() {}",
                count(event.server().worlds()), event.server().overworld().dimension(), diamonds.item().id(), diamonds.count(),
                diamonds.item().maxStackSize(), Quench.server().isPresent() ? "has it" : "is empty");
    }

    @Listen
    static void onServerTick(ServerTickEvent.End event) {
        serverTicks++;
    }

    @Listen
    static void onWorldTick(WorldTickEvent.End event) {
        WORLD_TICKS.merge(event.world().dimension(), 1, Integer::sum);
    }

    @Listen
    static void onServerStopping(ServerStoppingEvent event) {
        ExampleMod.LOGGER.info("Example Mod counted {} server ticks before stopping, and these world ticks: {}", serverTicks, WORLD_TICKS);
    }

    @Listen
    static void onPlayerJoin(PlayerJoinEvent event) {
        event.player().sendMessage("Example Mod says hello, " + event.player().name() + ", through Quench's events");
        ExampleMod.LOGGER.info("{} joined at ({}, {}, {})", event.player().name(), event.player().blockPos().x(), event.player().blockPos().y(),
                event.player().blockPos().z());
        if (DEMO) {
            QPos below = event.player().blockPos().below();
            ExampleMod.LOGGER.info("Demo: {} breaks the {} under them: {}", event.player().name(), event.player().world().blockState(below).block().id(),
                    event.player().breakBlock(below) ? "broken" : "refused");
            // A ruby block beside them, broken by hand: onBlockBreak cancels that
            QServerWorld world = (QServerWorld) event.player().world();
            QPos ruby = event.player().blockPos().relative(QDirection.EAST, 2);
            world.setBlockState(ruby, QBlock.of("examplemod:ruby_block").defaultState());
            ExampleMod.LOGGER.info("Demo: {} breaks a ruby block {}: {}", event.player().name(),
                    event.player().mainHandItem().isEmpty() ? "by hand" : "holding " + event.player().mainHandItem().item().id(),
                    event.player().breakBlock(ruby) ? "broken" : "refused, and it's still " + world.blockState(ruby).block().id());
            DemoActions.useLamp(event.player(), world);
        }
    }

    /** Ruby blocks don't break by hand: early, so other mods' listeners see it's cancelled. */
    @Listen(priority = Priority.EARLY)
    static void onBlockBreak(BlockBreakEvent event) {
        if (rubyBlock == null) {
            rubyBlock = QBlock.of("examplemod:ruby_block");
        }
        if (event.state().is(rubyBlock) && event.player().mainHandItem().isEmpty()) {
            event.cancel();
            event.player().sendMessage("Ruby blocks are too hard to break by hand");
        }
    }

    @Listen
    static void onBlockBroken(BlockBrokenEvent event) {
        ExampleMod.LOGGER.info("{} broke {} at ({}, {}, {})", event.player().name(), event.state().block().id(), event.pos().x(), event.pos().y(),
                event.pos().z());
    }

    @Listen
    static void onDeath(EntityDeathEvent event) {
        ExampleMod.LOGGER.info("A {} died of {}{}", event.entity().type(), event.damageType(),
                event.attacker().map(attacker -> ", attacked by a " + attacker.type()).orElse(""));
    }

    @Listen
    static void onClientTick(ClientTickEvent.End event) {
        clientTicks++;
    }

    @Listen
    static void onClientWorldJoin(ClientWorldJoinEvent event) {
        ExampleMod.LOGGER.info("The client joined {} after {} client ticks", event.world().dimension(), clientTicks);
        if (DEMO) {
            DemoActions.creativeTabs(event.world());
        }
    }

    @Listen
    static void onClientWorldLeave(ClientWorldLeaveEvent event) {
        ExampleMod.LOGGER.info("The client left {}", event.world().dimension());
    }

    private static int count(Iterable<?> things) {
        int count = 0;
        for (Object ignored : things) {
            count++;
        }
        return count;
    }
}
