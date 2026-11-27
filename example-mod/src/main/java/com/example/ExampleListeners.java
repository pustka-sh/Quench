package com.example;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import sh.pustka.quench.api.Quench;
import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.block.QBlock;
import sh.pustka.quench.api.client.HudCanvas;
import sh.pustka.quench.api.client.QClient;
import sh.pustka.quench.api.event.Listen;
import sh.pustka.quench.api.event.Priority;
import sh.pustka.quench.api.event.client.ClientSectionChangeEvent;
import sh.pustka.quench.api.event.client.ClientTickEvent;
import sh.pustka.quench.api.event.client.ClientWorldJoinEvent;
import sh.pustka.quench.api.event.client.ClientWorldLeaveEvent;
import sh.pustka.quench.api.event.client.HudBarEvent;
import sh.pustka.quench.api.event.client.HudRenderEvent;
import sh.pustka.quench.api.event.client.ItemTooltipEvent;
import sh.pustka.quench.api.event.client.WorldOverlayEvent;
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
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.work.Workers;
import sh.pustka.quench.api.world.QDirection;
import sh.pustka.quench.api.world.QPos;
import sh.pustka.quench.api.world.QServerWorld;
import sh.pustka.quench.api.world.WorldSnapshot;

/**
 * Example Mod's event listeners. Tongs finds the {@code @Listen} methods as the mod builds and lists
 * them in its quench.mod.json, so Quench never looks through the mod's classes for them.
 *
 * <p>{@code -Dexamplemod.demo=events} also makes each player who joins break the block they stand
 * on, so the block events can be tried without playing. {@code -Dexamplemod.demo=food} brings each
 * player in hungry and hurt, holding cooked beef, for a food HUD mod such as AppleSkin to show.
 * {@code -Dexamplemod.demo=overlay}, in singleplayer, presses F7, Light Overlay's key, and takes
 * screenshots of the ground before and after a torch is placed where the player looks.
 */
public final class ExampleListeners {
    private static final boolean DEMO = "events".equals(System.getProperty("examplemod.demo"));
    private static final boolean FOOD_DEMO = "food".equals(System.getProperty("examplemod.demo"));
    private static final boolean OVERLAY_DEMO = "overlay".equals(System.getProperty("examplemod.demo"));
    private static final Map<QId, Integer> WORLD_TICKS = new HashMap<>();
    private static final QId XP_BACKGROUND = QId.of("minecraft", "hud/experience_bar_background");
    private static final QId XP_PROGRESS = QId.of("minecraft", "hud/experience_bar_progress");
    private static final QId HEART = QId.of("minecraft", "hud/heart/full");
    private static final QId DIAMOND_TEXTURE = QId.of("minecraft", "textures/item/diamond.png");
    private static final QId ZOMBIE = QId.of("minecraft", "zombie");
    private static QBlock rubyBlock;
    /** What the ruby block's tooltip image shows: a ruby lamp and the block itself, made once, in the game. */
    private static QItemStack[] rubyTooltipItems;
    private static int serverTicks;
    private static int clientTicks;
    private static int sectionChanges;
    private static int demoTicks;
    private static boolean showHud = true;

    private ExampleListeners() {
    }

    /** Item stacks can be made from here on: Minecraft gave items their details as the registries froze. */
    @Listen
    static void onServerStarted(ServerStartedEvent event) {
        QItemStack diamonds = QItemStack.of(QItem.of("minecraft:diamond"), 3);
        ExampleMod.LOGGER.info("Example Mod saw the server start: {} dimensions, the first {}; {} x{} stacks to {}; Quench.server() {}",
                count(event.server().worlds()), event.server().overworld().dimension(), diamonds.item().id(), diamonds.count(),
                diamonds.item().maxStackSize(), Quench.server().isPresent() ? "has it" : "is empty");
        QServerWorld overworld = event.server().overworld();
        ExampleMod.LOGGER.info("The overworld is {}{}; health comes back by itself: {}; random tick speed {}", overworld.difficulty(),
                overworld.isHardcore() ? ", hardcore" : "", event.server().booleanRule(QId.of("minecraft", "natural_health_regeneration")),
                event.server().intRule(QId.of("minecraft", "random_tick_speed")));
        for (String food : List.of("minecraft:golden_apple", "minecraft:rotten_flesh", "minecraft:cooked_beef", "minecraft:stick")) {
            ExampleMod.LOGGER.info("Eating {}: {}", food, QItemStack.of(QItem.of(food), 1).food()
                    .map(values -> values.nutrition() + " food, " + values.saturation() + " saturation" + (values.canAlwaysEat() ? ", any time" : "")
                            + (values.isHarmful() ? ", harmful" : "") + ", effects " + values.effects())
                    .orElse("it isn't food"));
        }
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
        ExampleMessages.greet(event.player());
        QItemStack.of(QItem.of("minecraft:cooked_beef"), 1).food().ifPresent(beef -> ExampleMod.LOGGER.info(
                "{} can eat cooked beef: {}; has regeneration: {}", event.player().name(), event.player().canEat(beef),
                event.player().hasEffect(QId.of("minecraft", "regeneration"))));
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
            ServerDemoActions.useLamp(event.player(), world);
            countBlocksOnAWorker(event.player(), world);
            ServerDemoActions.profile(event.player());
        }
        if (FOOD_DEMO) {
            ServerDemoActions.makeHungry(event.player());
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
        if (ExampleClient.toggleHud != null && ExampleClient.toggleHud.wasPressed()) {
            showHud = !showHud;
        }
        if (DEMO && event.client().world().isPresent()) {
            demoTicks++;
            if (demoTicks == 50) {
                DemoActions.showRubyTooltip(true);
            } else if (demoTicks == 60) {
                ExampleMod.LOGGER.info("Demo: sections of the client's world changed {} times since it started", sectionChanges);
                DemoActions.checkRendering(event.client());
            } else if (demoTicks == 61) {
                DemoActions.showRubyTooltip(false);
            }
        }
        if (FOOD_DEMO && event.client().world().isPresent()) {
            demoTicks++;
            // Two screenshots 16 ticks apart, half of AppleSkin's flashing, so at least one shows what food in hand gives
            if (demoTicks == 50) {
                DemoActions.showHeldTooltip(event.client(), true);
            } else if (demoTicks == 60 || demoTicks == 76) {
                DemoActions.checkFood(event.client());
            } else if (demoTicks == 77) {
                DemoActions.showHeldTooltip(event.client(), false);
            }
        }
        if (OVERLAY_DEMO && event.client().world().isPresent()) {
            demoTicks++;
            // F7, then the ground before and after a torch lights it
            if (demoTicks == 20) {
                DemoActions.lookDown(event.client());
                DemoActions.pressKey(296);
                ExampleMod.LOGGER.info("Demo: pressed F7, Light Overlay's key");
            } else if (demoTicks == 80 || demoTicks == 140) {
                DemoActions.screenshot(event.client());
            } else if (demoTicks == 100) {
                DemoActions.placeTorchWhereLooking(event.client());
            }
        }
    }

    /** A line in the top left corner, with the item the player holds: the G key shows or hides it. */
    @Listen
    static void onHud(HudRenderEvent event) {
        if (!showHud) {
            return;
        }
        HudCanvas canvas = event.canvas();
        String text = "Example Mod: " + clientTicks + " client ticks";
        canvas.fill(2, 2, 26 + canvas.textWidth(text), 22, 0x80000000);
        event.client().player().ifPresent(player -> canvas.item(player.mainHandItem(), 4, 4));
        canvas.text(text, 22, 8, 0xFFFFD700);
        // Under it, a bar that fills every 5 seconds, from part of Minecraft's experience bar, and half-size text
        canvas.sprite(XP_BACKGROUND, 2, 24, 91, 5);
        canvas.spritePart(XP_PROGRESS, 91, 5, 0, 0, 2, 24, clientTicks % 100 * 91 / 100, 5, 0xFFFFFFFF);
        canvas.scaled(0.5f, 2, 31, small -> small.text("Example Mod, at half size", 0, 0, 0xFFFFFFFF));
    }

    /**
     * Lined up with the status bars: the player's saturation, which Minecraft doesn't show, beside
     * the food bar, and a half see-through heart left of the hearts.
     */
    @Listen
    static void onHudBar(HudBarEvent.Post event) {
        if (!showHud) {
            return;
        }
        if (event.bar() == HudBarEvent.Bar.FOOD) {
            event.client().player().ifPresent(player -> event.canvas().text(String.format(Locale.ROOT, "%.1f", player.saturation()),
                    event.right() + 3, event.top() + 1, 0xFFFFCC33));
        } else {
            event.canvas().sprite(HEART, event.left() - 11, event.top(), 9, 9, 0x80FFFFFF);
        }
    }

    /** A box around each block two steps from the player, and a label above the player. */
    @Listen
    static void onWorldOverlay(WorldOverlayEvent event) {
        if (!DEMO) {
            return;
        }
        QClient.get().player().ifPresent(player -> {
            QPos feet = player.blockPos();
            for (QDirection direction : List.of(QDirection.NORTH, QDirection.SOUTH, QDirection.EAST, QDirection.WEST)) {
                event.overlay().box(feet.relative(direction, 2), 0xFFFF55FF);
            }
            event.overlay().text("Example Mod's overlay", player.x(), player.y() + 2.6, player.z(), 0xFFFFD700);
        });
    }

    @Listen
    static void onTooltip(ItemTooltipEvent event) {
        if (rubyBlock == null) {
            rubyBlock = QBlock.of("examplemod:ruby_block");
        }
        if (event.stack().is(rubyBlock.item())) {
            event.add("Too hard to break by hand", 0xE04050);
            if (rubyTooltipItems == null) {
                rubyTooltipItems = new QItemStack[] {QItemStack.of(QItem.of("examplemod:ruby_lamp"), 1), QItemStack.of(rubyBlock.item(), 1)};
            }
            // The image draws each frame the tooltip shows, long after the event, so it keeps its own things, not the event
            QItemStack[] items = rubyTooltipItems;
            event.addImage(52, 18, (canvas, x, y) -> {
                canvas.item(items[0], x, y);
                canvas.item(items[1], x + 18, y);
                canvas.texture(DIAMOND_TEXTURE, x + 36, y, 0, 0, 16, 16, 16, 16, 0xFFFFFFFF);
            });
            event.add(QClient.get().isShiftDown() ? "A ruby lamp lights up when used" : "Hold Shift for more");
        }
    }

    /** Counted for the demo; a mod that works things out per section would note it to redo later. */
    @Listen
    static void onSectionChange(ClientSectionChangeEvent event) {
        sectionChanges++;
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

    /** What the worker found around a player. */
    private record Counts(int solid, int daylit, int zombieSpots, QId biome) {
    }

    /**
     * Counts the blocks around the player on one of Quench's worker threads, from a snapshot taken
     * here on the server thread, then tells the player back on the server thread. It also counts the
     * dark places a zombie could spawn: on a block it can stand on, with room for it above.
     */
    private static void countBlocksOnAWorker(QPlayer player, QServerWorld world) {
        QPos center = player.blockPos();
        WorldSnapshot area = world.snapshot(center.offset(-16, -16, -16), center.offset(16, 16, 16));
        Workers.submit(() -> {
            int solid = 0;
            int daylit = 0;
            int zombieSpots = 0;
            for (int x = center.x() - 16; x <= center.x() + 16; x++) {
                for (int y = center.y() - 16; y <= center.y() + 16; y++) {
                    for (int z = center.z() - 16; z <= center.z() + 16; z++) {
                        solid += area.blockState(x, y, z).isAir() ? 0 : 1;
                        daylit += area.skyLight(x, y, z) == 15 ? 1 : 0;
                        if (area.canSpawnOn(x, y - 1, z, ZOMBIE) && area.collisionHeight(x, y, z) == 0 && area.collisionHeight(x, y + 1, z) == 0
                                && !area.blockState(x, y, z).hasFluid() && area.blockLight(x, y, z) == 0 && area.skyLight(x, y, z) == 0) {
                            zombieSpots++;
                        }
                    }
                }
            }
            ExampleMod.LOGGER.info("Demo: counted 35,937 blocks on {}", Thread.currentThread().getName());
            return new Counts(solid, daylit, zombieSpots, area.biome(center.x(), center.y(), center.z()));
        }).thenOnMain(counts -> {
            ExampleMod.LOGGER.info("Demo: back on {}: {} solid blocks around {}, {} in full daylight, {} dark places a zombie could spawn, in {}"
                    + " (the world says {})", Thread.currentThread().getName(), counts.solid(), player.name(), counts.daylit(), counts.zombieSpots(),
                    counts.biome(), world.biome(center));
            player.sendMessage("Example Mod's worker counted " + counts.solid() + " blocks around you");
        });
    }

    private static int count(Iterable<?> things) {
        int count = 0;
        for (Object ignored : things) {
            count++;
        }
        return count;
    }
}
