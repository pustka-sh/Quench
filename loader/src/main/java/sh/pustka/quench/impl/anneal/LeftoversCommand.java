package sh.pustka.quench.impl.anneal;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.Util;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.storage.SimpleRegionStorage;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@code /quench leftovers} lists what removed mods left in the world, and
 * {@code /quench leftovers delete <mod>} deletes one mod's leftovers on purpose. See
 * {@link Leftovers} for what counts.
 *
 * <p>Both start by saving the world, then read every saved chunk and player through the game's
 * own storage, on a thread of their own, which changes nothing. Deleting then works through what
 * that found on the server thread, a little at a time:
 * <ul>
 *   <li>a chunk in memory is changed there, through the game, the way {@code /setblock} and
 *       {@code /data} change things, so players see it happen;</li>
 *   <li>a chunk that isn't in memory is read, changed and written back as saved. The server
 *       thread starts every chunk load and save, so nothing can load or save that chunk in
 *       between, and the storage keeps the write in order after any save already queued;</li>
 *   <li>players online are changed in memory, and the rest in their saved files.</li>
 * </ul>
 * Anything moved somewhere new between the reading and the deleting can be missed, so running
 * the command again finds it.
 */
public final class LeftoversCommand {
    private static final Logger LOGGER = LoggerFactory.getLogger("Anneal");
    /** Chunk reads kept queued with the game's storage at once, so the game's own reads wait behind few. */
    private static final int READS_IN_FLIGHT = 8;
    /** How long each step of deleting may take on the server thread. */
    private static final long STEP_NANOS = 10_000_000L;
    /** How many steps in a row to wait on entities still being read before leaving them. */
    private static final int WAITING_STEPS = 200;
    /** The server going through its world now, if one is. */
    private static final AtomicReference<MinecraftServer> RUNNING = new AtomicReference<>();
    /** The namespaces the last search found, to suggest for deleting. */
    private static volatile Set<String> lastFound = Set.of();

    private LeftoversCommand() {
    }

    public static void register(LiteralArgumentBuilder<CommandSourceStack> quench) {
        quench.then(Commands.literal("leftovers")
                .executes(context -> list(context.getSource()))
                .then(Commands.literal("delete")
                        .then(Commands.argument("mod", StringArgumentType.word())
                                .suggests((context, builder) -> SharedSuggestionProvider.suggest(lastFound, builder))
                                .executes(context -> delete(context.getSource(), StringArgumentType.getString(context, "mod"))))));
    }

    private static int list(CommandSourceStack source) {
        if (!begin(source)) {
            return 0;
        }
        source.sendSuccess(() -> Component.literal("Looking through the world for what removed mods left behind..."), false);
        Scan.run(source.getServer(), Anneal.leftoverRules(namespace -> true), scan -> {
            finished(source.getServer());
            lastFound = scan.found.namespaces();
            report(source, scan);
        }, error -> fail(source, error));
        return 1;
    }

    private static int delete(CommandSourceStack source, String namespace) {
        if (namespace.equals("minecraft")) {
            source.sendFailure(Component.literal("Vanilla's own blocks, items and entities are never leftovers"));
            return 0;
        }
        if (!Identifier.isValidNamespace(namespace)) {
            source.sendFailure(Component.literal("\"" + namespace + "\" isn't a mod id"));
            return 0;
        }
        if (!begin(source)) {
            return 0;
        }
        source.sendSuccess(() -> Component.literal("Looking for what " + namespace + " left behind..."), false);
        Leftovers.Rules rules = Anneal.leftoverRules(namespace::equals);
        Scan.run(source.getServer(), rules, scan -> {
            Found.Mod found = scan.found.get(namespace);
            if (found == null) {
                finished(source.getServer());
                source.sendSuccess(() -> Component.literal(namespace + " left nothing behind"), false);
                return;
            }
            source.sendSuccess(() -> Component.literal("Deleting " + describe(found) + " from " + namespace + "..."), false);
            new Deletion(source, namespace, rules, scan).step();
        }, error -> fail(source, error));
        return 1;
    }

    /** One search at a time per server; a stopped server's doesn't count. */
    private static boolean begin(CommandSourceStack source) {
        MinecraftServer server = source.getServer();
        MinecraftServer busy = RUNNING.get();
        if (busy == server || busy != null && busy.isRunning() || !RUNNING.compareAndSet(busy, server)) {
            source.sendFailure(Component.literal("Already going through the world for leftovers; wait for that to finish"));
            return false;
        }
        return true;
    }

    private static void finished(MinecraftServer server) {
        RUNNING.compareAndSet(server, null);
    }

    private static void fail(CommandSourceStack source, Throwable error) {
        finished(source.getServer());
        LOGGER.error("Couldn't go through the world for leftovers", error);
        source.sendFailure(Component.literal("Couldn't go through the world for leftovers: " + error + "; see the log"));
    }

    private static void report(CommandSourceStack source, Scan scan) {
        Map<String, Found.Mod> mods = scan.found.all();
        if (mods.isEmpty()) {
            source.sendSuccess(() -> Component.literal("Removed mods left nothing behind"), false);
        } else {
            String header = mods.size() == 1 ? "1 removed mod left things behind:" : mods.size() + " removed mods left things behind:";
            source.sendSuccess(() -> Component.literal(header), false);
            for (Map.Entry<String, Found.Mod> entry : mods.entrySet()) {
                String namespace = entry.getKey();
                Found.Mod mod = entry.getValue();
                MutableComponent line = Component.literal(namespace + ": " + describe(mod));
                if (mod.first != null) {
                    line.append(", including ").append(where(mod.first));
                }
                line.append(" ").append(Component.literal("[Delete]").withStyle(style -> style.withColor(ChatFormatting.RED)
                        .withClickEvent(new ClickEvent.SuggestCommand("/quench leftovers delete " + namespace))
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal("Puts the command in chat; send it to delete these for good")))));
                source.sendSuccess(() -> line, false);
                source.sendSuccess(() -> Component.literal("  " + byId(namespace, mod)).withStyle(ChatFormatting.GRAY), false);
            }
        }
        int unreadable = scan.unreadable.get();
        if (unreadable > 0) {
            source.sendSuccess(() -> Component.literal(unreadable + (unreadable == 1 ? " saved chunk or player" : " saved chunks or players")
                    + " couldn't be read, so they weren't checked; see the log"), false);
        }
    }

    static String describe(Found.Mod mod) {
        return describe(mod.blocks, mod.items, mod.entities);
    }

    /** "12 blocks, 10 items and 1 entity", leaving out what there's none of. */
    static String describe(long blocks, long items, long entities) {
        List<String> parts = new ArrayList<>();
        if (blocks > 0) {
            parts.add(blocks + (blocks == 1 ? " block" : " blocks"));
        }
        if (items > 0) {
            parts.add(items + (items == 1 ? " item" : " items"));
        }
        if (entities > 0) {
            parts.add(entities + (entities == 1 ? " entity" : " entities"));
        }
        if (parts.isEmpty()) {
            return "nothing";
        }
        if (parts.size() == 1) {
            return parts.getFirst();
        }
        return String.join(", ", parts.subList(0, parts.size() - 1)) + " and " + parts.getLast();
    }

    /** "ruby_block: 12 blocks and 10 items; ruby_marker: 1 entity", for the first few names. */
    private static String byId(String namespace, Found.Mod mod) {
        List<String> parts = new ArrayList<>();
        int shown = 0;
        for (Map.Entry<String, long[]> id : mod.ids.entrySet()) {
            if (shown++ == 6) {
                parts.add("and " + (mod.ids.size() - 6) + " more");
                break;
            }
            String name = id.getKey().startsWith(namespace + ":") ? id.getKey().substring(namespace.length() + 1) : id.getKey();
            parts.add(name + ": " + describe(id.getValue()[0], id.getValue()[1], id.getValue()[2]));
        }
        return String.join("; ", parts);
    }

    private static Component where(Location location) {
        if (location.holder() != null) {
            return Component.literal("some held by " + location.holder());
        }
        BlockPos pos = location.pos();
        String teleport = "/execute in " + location.dimension().identifier() + " run tp @s " + pos.getX() + " " + pos.getY() + " " + pos.getZ();
        Component coordinates = ComponentUtils.wrapInSquareBrackets(Component.translatable("chat.coordinates", pos.getX(), pos.getY(), pos.getZ()))
                .withStyle(style -> style.withColor(ChatFormatting.GREEN)
                        .withClickEvent(new ClickEvent.SuggestCommand(teleport))
                        .withHoverEvent(new HoverEvent.ShowText(Component.translatable("chat.coordinates.tooltip"))));
        return Component.literal("one at ").append(coordinates).append(" in " + dimensionName(location.dimension()));
    }

    private static String dimensionName(ResourceKey<Level> dimension) {
        if (dimension == Level.OVERWORLD) {
            return "the Overworld";
        }
        if (dimension == Level.NETHER) {
            return "the Nether";
        }
        if (dimension == Level.END) {
            return "the End";
        }
        return dimension.identifier().toString();
    }

    /** A saved player's data, upgraded from an older version the way Minecraft does when they join. */
    static CompoundTag readPlayer(MinecraftServer server, Path file) throws IOException {
        CompoundTag player = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
        int version = NbtUtils.getDataVersion(player, -1);
        if (version < WorldStorage.currentDataVersion()) {
            player = DataFixTypes.PLAYER.updateToCurrentVersion(server.getFixerUpper(), player, version);
            NbtUtils.addCurrentDataVersion(player);
        }
        return player;
    }

    private static UUID uuidOf(Path playerFile) {
        String name = playerFile.getFileName().toString();
        if (!name.endsWith(".dat")) {
            return null;
        }
        try {
            return UUID.fromString(name.substring(0, name.length() - ".dat".length()));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String name(MinecraftServer server, UUID uuid) {
        try {
            return server.services().nameToIdCache().get(uuid).map(NameAndId::name).orElse(uuid.toString());
        } catch (RuntimeException e) {
            return uuid.toString();
        }
    }

    /** Runs a step on the server thread later, from another thread, so the server finishes what it's doing first. */
    private static void later(MinecraftServer server, Runnable step, long delayMillis) {
        CompletableFuture.delayedExecutor(delayMillis, TimeUnit.MILLISECONDS).execute(() -> server.execute(step));
    }

    /** Where a leftover is: a spot in a dimension, or a player's data. */
    private record Location(ResourceKey<Level> dimension, BlockPos pos, String holder) {
        static Location heldBy(String holder) {
            return new Location(null, null, holder);
        }
    }

    /** What was found, or deleted, by namespace. Added to from several threads. */
    static final class Found {
        static final class Mod {
            long blocks;
            long items;
            long entities;
            /** Blocks, items and entities by name. */
            final Map<String, long[]> ids = new TreeMap<>();
            Location first;
        }

        private final Map<String, Mod> mods = new TreeMap<>();

        synchronized void add(Leftovers.Kind kind, String id, int count, Location where) {
            Mod mod = mods.computeIfAbsent(Leftovers.namespace(id), namespace -> new Mod());
            long[] byKind = mod.ids.computeIfAbsent(id, name -> new long[3]);
            switch (kind) {
                case BLOCK -> mod.blocks += count;
                case ITEM -> mod.items += count;
                case ENTITY -> mod.entities += count;
            }
            byKind[kind.ordinal()] += count;
            if (mod.first == null && where != null) {
                mod.first = where;
            }
        }

        synchronized Mod get(String namespace) {
            return mods.get(namespace);
        }

        synchronized Set<String> namespaces() {
            return Set.copyOf(mods.keySet());
        }

        synchronized Map<String, Mod> all() {
            return new TreeMap<>(mods);
        }
    }

    /** One level's storage: its folder, its chunks', and its entities'. */
    private record LevelStorage(ServerLevel level, Path folder, SimpleRegionStorage chunks, SimpleRegionStorage entities,
                                Supplier<CompoundTag> fixContext) {
    }

    /** Reads the whole world as saved, and every player, for leftovers. Changes nothing. */
    private static final class Scan {
        final MinecraftServer server;
        final Leftovers.Rules rules;
        final Found found = new Found();
        /** The chunks, by dimension, whose blocks or block entities hold leftovers. */
        final Map<ResourceKey<Level>, LongSet> chunks = new HashMap<>();
        /** The chunks, by dimension, whose entities hold leftovers. */
        final Map<ResourceKey<Level>, LongSet> entityChunks = new HashMap<>();
        /** Players, online or not, whose data holds leftovers. */
        final Set<UUID> players = ConcurrentHashMap.newKeySet();
        final AtomicInteger unreadable = new AtomicInteger();

        private Scan(MinecraftServer server, Leftovers.Rules rules) {
            this.server = server;
            this.rules = rules;
        }

        /** Starts on the server thread, reads on a thread of its own, and reports back on the server thread. */
        static void run(MinecraftServer server, Leftovers.Rules rules, Consumer<Scan> done, Consumer<Throwable> failed) {
            Scan scan = new Scan(server, rules);
            List<LevelStorage> levels = new ArrayList<>();
            Set<UUID> online = new HashSet<>();
            try {
                // So what's saved is what's in the world, the way /save-all flush does it
                server.saveEverything(true, true, false);
                for (ServerLevel level : server.getAllLevels()) {
                    CompoundTag context = WorldStorage.chunkFixContext(level);
                    levels.add(new LevelStorage(level, WorldStorage.folder(server, level), level.getChunkSource().chunkMap,
                            WorldStorage.entities(level), context::copy));
                }
                // Players online are read from memory; their files are older
                for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                    online.add(player.getUUID());
                    TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, player.registryAccess());
                    player.saveWithoutId(output);
                    scan.player(output.buildResult(), player.getUUID(), player.getPlainTextName());
                }
            } catch (RuntimeException | LinkageError e) {
                failed.accept(e);
                return;
            }
            Path playerFolder = server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
            Thread thread = new Thread(() -> {
                Throwable error = null;
                try {
                    for (LevelStorage level : levels) {
                        scan.level(level);
                    }
                    scan.offlinePlayers(playerFolder, online);
                } catch (Throwable e) {
                    error = e;
                }
                if (!server.isRunning()) {
                    // Nothing to report to; don't keep the stopped server around
                    finished(server);
                    return;
                }
                Throwable result = error;
                server.execute(() -> {
                    try {
                        if (result != null) {
                            failed.accept(result);
                        } else {
                            done.accept(scan);
                        }
                    } catch (RuntimeException | LinkageError e) {
                        failed.accept(e);
                    }
                });
            }, "Quench leftovers");
            thread.setDaemon(true);
            thread.start();
        }

        private void level(LevelStorage storage) throws IOException, InterruptedException {
            ResourceKey<Level> dimension = storage.level().dimension();
            int current = WorldStorage.currentDataVersion();
            read(storage.chunks(), WorldStorage.savedChunks(storage.folder().resolve("region")), (pos, saved) -> {
                CompoundTag chunk = storage.chunks().upgradeChunkTag(saved, -1, storage.fixContext().get(), current);
                Leftovers.chunk(chunk, rules, sink(dimension, pos, chunks), false);
            });
            read(storage.entities(), WorldStorage.savedChunks(storage.folder().resolve("entities")), (pos, saved) -> {
                CompoundTag chunk = storage.entities().upgradeChunkTag(saved, -1);
                Leftovers.entityChunk(chunk, rules, sink(dimension, pos, entityChunks), false);
            });
        }

        private void offlinePlayers(Path folder, Set<UUID> online) throws IOException {
            if (!Files.isDirectory(folder)) {
                return;
            }
            try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, "*.dat")) {
                for (Path file : files) {
                    UUID uuid = uuidOf(file);
                    if (uuid == null || online.contains(uuid)) {
                        continue;
                    }
                    try {
                        player(readPlayer(server, file), uuid, name(server, uuid));
                    } catch (IOException | RuntimeException e) {
                        unreadable.incrementAndGet();
                        LOGGER.warn("Couldn't check player data {} for leftovers", file, e);
                    }
                }
            }
        }

        private void player(CompoundTag data, UUID uuid, String name) {
            Leftovers.player(data, rules, (kind, id, count, pos) -> {
                found.add(kind, id, count, Location.heldBy(name));
                players.add(uuid);
            }, false);
        }

        private Leftovers.Sink sink(ResourceKey<Level> dimension, long chunk, Map<ResourceKey<Level>, LongSet> where) {
            return (kind, id, count, pos) -> {
                found.add(kind, id, count, pos == null ? null : new Location(dimension, pos, null));
                synchronized (where) {
                    where.computeIfAbsent(dimension, key -> new LongOpenHashSet()).add(chunk);
                }
            };
        }

        /** Reads saved chunks through the game's storage, a few at a time, and looks through each here. */
        private void read(SimpleRegionStorage storage, LongList positions, ChunkReader reader) throws InterruptedException {
            BlockingQueue<Read> done = new LinkedBlockingQueue<>();
            int next = 0;
            int inFlight = 0;
            while (next < positions.size() || inFlight > 0) {
                while (inFlight < READS_IN_FLIGHT && next < positions.size()) {
                    long pos = positions.getLong(next++);
                    storage.read(ChunkPos.unpack(pos)).whenComplete((tag, error) -> done.add(new Read(pos, tag, error)));
                    inFlight++;
                }
                Read read = done.poll(1, TimeUnit.SECONDS);
                if (read == null) {
                    if (!server.isRunning()) {
                        throw new CancellationException("The server stopped");
                    }
                    continue;
                }
                inFlight--;
                if (read.error() != null) {
                    unreadable.incrementAndGet();
                    LOGGER.warn("Couldn't read saved chunk {} to check it for leftovers", ChunkPos.unpack(read.pos()), read.error());
                    continue;
                }
                if (read.tag() == null || read.tag().isEmpty()) {
                    continue;
                }
                try {
                    reader.read(read.pos(), read.tag().get());
                } catch (RuntimeException e) {
                    unreadable.incrementAndGet();
                    LOGGER.warn("Couldn't check saved chunk {} for leftovers", ChunkPos.unpack(read.pos()), e);
                }
            }
        }

        private record Read(long pos, Optional<CompoundTag> tag, Throwable error) {
        }

        @FunctionalInterface
        private interface ChunkReader {
            void read(long pos, CompoundTag saved);
        }
    }

    /** Deletes what a scan found, on the server thread, a step at a time. */
    private static final class Deletion {
        private final CommandSourceStack source;
        private final String namespace;
        private final Leftovers.Rules rules;
        private final MinecraftServer server;
        private final Scan scan;
        private final Found deleted = new Found();
        private final List<Work> work = new ArrayList<>();
        private int waitingSteps;
        private int failed;

        /** The chunks left to go through in one level's chunk or entity storage. */
        private record Work(ServerLevel level, boolean entities, LongArrayFIFOQueue positions) {
        }

        Deletion(CommandSourceStack source, String namespace, Leftovers.Rules rules, Scan scan) {
            this.source = source;
            this.namespace = namespace;
            this.rules = rules;
            this.server = source.getServer();
            this.scan = scan;
            add(scan.chunks, false);
            add(scan.entityChunks, true);
        }

        private void add(Map<ResourceKey<Level>, LongSet> chunks, boolean entities) {
            for (Map.Entry<ResourceKey<Level>, LongSet> entry : chunks.entrySet()) {
                ServerLevel level = server.getLevel(entry.getKey());
                if (level != null) {
                    LongArrayFIFOQueue positions = new LongArrayFIFOQueue();
                    for (LongIterator pos = entry.getValue().iterator(); pos.hasNext(); ) {
                        positions.enqueue(pos.nextLong());
                    }
                    work.add(new Work(level, entities, positions));
                }
            }
        }

        void step() {
            if (!server.isRunning()) {
                finished(server);
                return;
            }
            try {
                long until = Util.getNanos() + STEP_NANOS;
                boolean progress = false;
                for (Work next : work) {
                    // Each chunk at most once a step, so ones still loading don't hold up the rest
                    for (int tries = next.positions().size(); tries > 0 && Util.getNanos() < until; tries--) {
                        long pos = next.positions().dequeueLong();
                        if (next.entities() ? deleteEntities(next.level(), pos) : deleteChunk(next.level(), pos)) {
                            progress = true;
                        } else {
                            next.positions().enqueue(pos);
                        }
                    }
                }
                int left = work.stream().mapToInt(next -> next.positions().size()).sum();
                if (left > 0) {
                    waitingSteps = progress ? 0 : waitingSteps + 1;
                    if (waitingSteps > WAITING_STEPS) {
                        finish(left);
                    } else {
                        // Straight on while there's work; a tick later while waiting on entities to load
                        later(server, this::step, progress ? 0 : 50);
                    }
                    return;
                }
                players();
                looseEntities();
                finish(0);
            } catch (RuntimeException | LinkageError e) {
                fail(source, e);
            }
        }

        /** A chunk's blocks and block entities: in memory if it's there, otherwise as saved. */
        private boolean deleteChunk(ServerLevel level, long pos) {
            try {
                ChunkMap chunks = level.getChunkSource().chunkMap;
                int x = ChunkPos.getX(pos);
                int z = ChunkPos.getZ(pos);
                if (WorldStorage.chunkInMemory(chunks, pos)) {
                    // Through the game, which finishes loading it first if it has to
                    deleteLoaded(level, level.getChunk(x, z));
                    return true;
                }
                ChunkPos chunkPos = new ChunkPos(x, z);
                CompoundTag saved = chunks.read(chunkPos).join().orElse(null);
                if (saved == null) {
                    return true;
                }
                CompoundTag chunk = chunks.upgradeChunkTag(saved, -1, WorldStorage.chunkFixContext(level), WorldStorage.currentDataVersion());
                if (Leftovers.chunk(chunk, rules, sink(level), true)) {
                    chunks.write(chunkPos, chunk);
                }
            } catch (RuntimeException e) {
                failed++;
                LOGGER.error("Couldn't delete leftovers from chunk {} in {}", ChunkPos.unpack(pos), level.dimension().identifier(), e);
            }
            return true;
        }

        private void deleteLoaded(ServerLevel level, LevelChunk chunk) {
            Leftovers.Sink sink = sink(level);
            for (BlockEntity blockEntity : List.copyOf(chunk.getBlockEntities().values())) {
                BlockPos pos = blockEntity.getBlockPos();
                if (blockEntity instanceof PlaceholderBlockEntity placeholder) {
                    String original = placeholder.originalState() == null ? null : placeholder.originalState().getString("id").orElse(null);
                    if (rules.block(original)) {
                        sink.found(Leftovers.Kind.BLOCK, original, 1, pos);
                        level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                    }
                    continue;
                }
                // The way /data changes a block entity
                CompoundTag data = blockEntity.saveWithFullMetadata(level.registryAccess());
                if (Leftovers.blockEntity(data, rules, sink, true)) {
                    BlockState state = level.getBlockState(pos);
                    blockEntity.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), data));
                    blockEntity.setChanged();
                    level.sendBlockUpdated(pos, state, state, Block.UPDATE_ALL);
                }
            }
        }

        /** A chunk's entities: in memory if they're there, otherwise as saved, or later if they're being read. */
        private boolean deleteEntities(ServerLevel level, long pos) {
            try {
                ChunkPos chunk = ChunkPos.unpack(pos);
                switch (WorldStorage.entityChunk(level, pos)) {
                    case LOADING -> {
                        return false;
                    }
                    case LOADED -> {
                        AABB area = new AABB(chunk.getMinBlockX(), level.getMinY(), chunk.getMinBlockZ(),
                                chunk.getMaxBlockX() + 1, level.getMaxY() + 1, chunk.getMaxBlockZ() + 1);
                        for (Entity entity : level.getEntities((Entity) null, area, entity -> !(entity instanceof Player))) {
                            deleteLoaded(level, entity);
                        }
                    }
                    case SAVED -> {
                        SimpleRegionStorage storage = WorldStorage.entities(level);
                        CompoundTag saved = storage.read(chunk).join().orElse(null);
                        if (saved != null) {
                            CompoundTag entities = storage.upgradeChunkTag(saved, -1);
                            if (Leftovers.entityChunk(entities, rules, sink(level), true)) {
                                storage.write(chunk, entities);
                            }
                        }
                    }
                }
            } catch (RuntimeException e) {
                failed++;
                LOGGER.error("Couldn't delete leftovers from the entities of chunk {} in {}", ChunkPos.unpack(pos), level.dimension().identifier(), e);
            }
            return true;
        }

        private void deleteLoaded(ServerLevel level, Entity entity) {
            if (entity.isRemoved()) {
                return;
            }
            Leftovers.Sink sink = sink(level);
            BlockPos pos = entity.blockPosition();
            if (entity instanceof PlaceholderEntity placeholder) {
                String original = placeholder.originalEntity() == null ? null : placeholder.originalEntity().getString("id").orElse(null);
                if (rules.entity(original)) {
                    sink.found(Leftovers.Kind.ENTITY, original, 1, pos);
                    // Its riders stay where they are
                    entity.ejectPassengers();
                    entity.discard();
                }
                return;
            }
            if (entity instanceof ItemEntity item) {
                ItemStack replacement = clean(item.getItem(), level, sink, pos);
                if (replacement != null && replacement.isEmpty()) {
                    item.discard();
                } else if (replacement != null) {
                    item.setItem(replacement);
                }
                return;
            }
            // The way /data changes an entity
            TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
            entity.saveWithoutId(output);
            CompoundTag data = output.buildResult();
            if (Leftovers.entity(data, rules, sink, true)) {
                UUID uuid = entity.getUUID();
                entity.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), data));
                entity.setUUID(uuid);
                entity.postDataManipulated();
            }
        }

        /** Players online, in memory, and the rest as saved. */
        private void players() {
            Set<UUID> online = new HashSet<>();
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                online.add(player.getUUID());
                ServerLevel level = player.level();
                Leftovers.Sink sink = heldBy(player.getPlainTextName());
                clean(player.getInventory(), level, sink);
                clean(player.getEnderChestInventory(), level, sink);
                // What's in a crafting grid or on the cursor, and whatever the player has open
                clean(player.inventoryMenu, level, sink);
                if (player.containerMenu != player.inventoryMenu) {
                    clean(player.containerMenu, level, sink);
                }
                Entity ride = player.getRootVehicle();
                if (ride != player) {
                    for (Entity entity : ride.getSelfAndPassengers().toList()) {
                        if (!(entity instanceof Player)) {
                            deleteLoaded(level, entity);
                        }
                    }
                }
            }
            Path folder = server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
            for (UUID uuid : scan.players) {
                Path file = folder.resolve(uuid + ".dat");
                if (online.contains(uuid) || !Files.isRegularFile(file)) {
                    continue;
                }
                try {
                    // Players join on the server thread, so this one can't while it's changed
                    CompoundTag data = readPlayer(server, file);
                    if (Leftovers.player(data, rules, heldBy(name(server, uuid)), true)) {
                        Path temp = Files.createTempFile(folder, uuid + "-", ".dat");
                        NbtIo.writeCompressed(data, temp);
                        Util.safeReplaceFile(file, temp, folder.resolve(uuid + ".dat_old"));
                    }
                } catch (IOException | RuntimeException e) {
                    failed++;
                    LOGGER.error("Couldn't delete leftovers from player data {}", file, e);
                }
            }
        }

        /** Placeholder entities and items that moved after the world was read, wherever they are now. */
        private void looseEntities() {
            for (ServerLevel level : server.getAllLevels()) {
                List<Entity> candidates = new ArrayList<>();
                level.getAllEntities().forEach(entity -> {
                    if (entity instanceof PlaceholderEntity || entity instanceof ItemEntity) {
                        candidates.add(entity);
                    }
                });
                for (Entity entity : candidates) {
                    deleteLoaded(level, entity);
                }
            }
        }

        private void clean(Container container, ServerLevel level, Leftovers.Sink sink) {
            for (int slot = 0; slot < container.getContainerSize(); slot++) {
                ItemStack replacement = clean(container.getItem(slot), level, sink, null);
                if (replacement != null) {
                    container.setItem(slot, replacement);
                }
            }
        }

        private void clean(AbstractContainerMenu menu, ServerLevel level, Leftovers.Sink sink) {
            for (Slot slot : menu.slots) {
                ItemStack replacement = clean(slot.getItem(), level, sink, null);
                if (replacement != null) {
                    slot.set(replacement);
                }
            }
            ItemStack carried = clean(menu.getCarried(), level, sink, null);
            if (carried != null) {
                menu.setCarried(carried);
            }
        }

        /** An item stack without leftovers: empty if it's one, rebuilt if it holds some, or null if it's fine as it is. */
        private ItemStack clean(ItemStack stack, ServerLevel level, Leftovers.Sink sink, BlockPos pos) {
            if (stack.isEmpty()) {
                return null;
            }
            RegistryOps<Tag> ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
            if (!(ItemStack.CODEC.encodeStart(ops, stack).result().orElse(null) instanceof CompoundTag saved)) {
                return null;
            }
            return switch (Leftovers.stack(saved, rules, sink, true, pos)) {
                case KEEP -> null;
                case REMOVE -> ItemStack.EMPTY;
                case CHANGED -> ItemStack.CODEC.parse(ops, saved).result().orElse(null);
            };
        }

        private Leftovers.Sink sink(ServerLevel level) {
            return (kind, id, count, pos) -> deleted.add(kind, id, count, pos == null ? null : new Location(level.dimension(), pos, null));
        }

        private Leftovers.Sink heldBy(String holder) {
            return (kind, id, count, pos) -> deleted.add(kind, id, count, Location.heldBy(holder));
        }

        private void finish(int left) {
            finished(server);
            Found.Mod mod = deleted.get(namespace);
            StringBuilder text = new StringBuilder("Deleted ").append(mod == null ? "nothing" : describe(mod)).append(" from ").append(namespace);
            if (left > 0) {
                text.append("; ").append(left).append(left == 1 ? " chunk was" : " chunks were").append(" still loading, so run the command again to finish");
            }
            if (failed > 0) {
                text.append("; ").append(failed).append(failed == 1 ? " place" : " places").append(" couldn't be changed, see the log");
            }
            Component message = Component.literal(text.toString());
            source.sendSuccess(() -> message, true);
        }
    }
}
