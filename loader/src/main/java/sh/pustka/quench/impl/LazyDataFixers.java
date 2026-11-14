package sh.pustka.quench.impl;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;

import com.google.common.util.concurrent.ThreadFactoryBuilder;
import com.mojang.datafixers.DSL;
import com.mojang.datafixers.DataFixer;
import com.mojang.datafixers.DataFixerBuilder;
import com.mojang.datafixers.schemas.Schema;
import com.mojang.serialization.Dynamic;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.util.filefix.FileFixerUpper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Minecraft's data fixers, built the first time something needs upgrading instead of as the game
 * starts. Vanilla builds every schema and fix since 2013 on the main thread at startup, and keeps
 * them, about 40 MB, for the rest of the game. A world, options file or structure saved by this
 * version needs none of it: the fixer returns such data as it is. So the patched
 * {@code DataFixers} hands out {@link #dataFixer()}, which does the same for data that's already
 * current and builds vanilla's fixer for anything older.
 *
 * <p>The file fixer, which moves a world's files around when its layout changed, is handed out
 * as a stand-in with no fixes. The patched {@code FileFixerUpper} swaps the stand-in for the real
 * one in each of its methods, except for a world saved by this version or a newer one: it never
 * needs file fixing, and opening it only passes its level data through the data fixer, which
 * returns current data as it is.
 *
 * <p>Vanilla also checks, as each block entity and entity type registers, that the data fixer
 * knows it; vanilla's own types always are, and Quench skips the check for them while the fixer
 * isn't built, see {@code DataFixerChecks}.
 */
public final class LazyDataFixers {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");
    private static final DataFixer FIXER = new Fixer();
    private static final Set<DSL.TypeReference> TO_OPTIMIZE = ConcurrentHashMap.newKeySet();
    private static final Object LOCK = new Object();
    private static volatile Built built;
    private static volatile FileFixerUpper standIn;

    private LazyDataFixers() {
    }

    /** The fixers once built: vanilla's data fixer and the file fixer made from it. */
    private record Built(DataFixerBuilder.Result result, FileFixerUpper fileFixer) {
    }

    /** Replaces {@code DataFixers.getDataFixer}. */
    public static DataFixer dataFixer() {
        return FIXER;
    }

    /** Replaces {@code DataFixers.getFileFixer}: the real file fixer once built, until then the stand-in. */
    public static FileFixerUpper fileFixer() {
        Built fixers = built;
        if (fixers != null) {
            return fixers.fileFixer();
        }
        FileFixerUpper fileFixer = standIn;
        if (fileFixer != null) {
            return fileFixer;
        }
        synchronized (LOCK) {
            if (built == null && standIn == null) {
                if (!hasStandInHooks()) {
                    // Unpatched, the stand-in's own empty fixes would be all an old world got
                    return build("hand out the file fixer").fileFixer();
                }
                // Its data fixer has no schemas: opening a world saved by this version only runs the
                // level data through it, and data already current comes back as it is
                standIn = new FileFixerUpper(new DataFixerBuilder(currentVersion()).build(), List.of(), 0);
            }
            return built != null ? built.fileFixer() : standIn;
        }
    }

    /**
     * True if {@code FileFixerUpper} got Quench's patch, which adds the field {@code quenchStandIns}
     * once every method of it swaps in the real file fixer.
     */
    private static boolean hasStandInHooks() {
        try {
            FileFixerUpper.class.getDeclaredField("quenchStandIns");
            return true;
        } catch (NoSuchFieldException e) {
            return false;
        }
    }

    /**
     * Replaces {@code DataFixers.optimize}, which vanilla's client calls at startup for the types
     * its world list reads. Optimizing needs the built fixer, so the types are kept and optimized
     * in the background once it's built; until then there's nothing to wait for.
     */
    public static CompletableFuture<?> optimize(Set<DSL.TypeReference> types) {
        Built fixers = built;
        if (fixers != null) {
            return optimize(fixers.result(), types);
        }
        TO_OPTIMIZE.addAll(types);
        return CompletableFuture.completedFuture(null);
    }

    /** True once vanilla's data fixer is built, which happens the first time something needs upgrading. */
    public static boolean isBuilt() {
        return built != null;
    }

    /** True if the game's data fixer is this one and still isn't built, so vanilla's registration checks would build it. */
    public static boolean deferred() {
        return DataFixers.getDataFixer() == FIXER && built == null;
    }

    /**
     * Called at the start of each patched {@code FileFixerUpper} method on {@code this}: the real
     * file fixer, built if need be, in place of the stand-in. Any other file fixer is returned as it is.
     */
    public static FileFixerUpper fileFixerFor(FileFixerUpper fileFixer) {
        return fileFixer == standIn && fileFixer != null ? build("fix a world's files").fileFixer() : fileFixer;
    }

    /**
     * Like {@link #fileFixerFor(FileFixerUpper)} for {@code requiresFileFixing}: a world saved by
     * this version or a newer one needs no file fixing, which the stand-in, with no fixes, answers.
     */
    public static FileFixerUpper fileFixerFor(FileFixerUpper fileFixer, int worldVersion) {
        if (fileFixer != standIn || fileFixer == null) {
            return fileFixer;
        }
        Built fixers = built;
        if (fixers != null) {
            return fixers.fileFixer();
        }
        return worldVersion >= currentVersion() ? fileFixer : build("check a world from data version " + worldVersion).fileFixer();
    }

    /**
     * Like {@link #fileFixerFor(FileFixerUpper)} for {@code fix}, which vanilla calls on every
     * world it opens, with the world's level data: the stand-in can open a world saved by this
     * version or a newer one, which gets no file fixing and whose level data is already current,
     * so only an older world gets the real file fixer.
     */
    public static FileFixerUpper fileFixerForWorld(FileFixerUpper fileFixer, Dynamic<?> levelData) {
        if (fileFixer != standIn || fileFixer == null) {
            return fileFixer;
        }
        Built fixers = built;
        if (fixers != null) {
            return fixers.fileFixer();
        }
        int worldVersion = NbtUtils.getDataVersion(levelData);
        return worldVersion >= currentVersion() ? fileFixer : build("open a world from data version " + worldVersion).fileFixer();
    }

    private static int currentVersion() {
        return SharedConstants.getCurrentVersion().dataVersion().version();
    }

    /** Builds vanilla's data and file fixers the way {@code DataFixers} does as it loads, once. */
    private static Built build(String reason) {
        Built fixers = built;
        if (fixers != null) {
            return fixers;
        }
        synchronized (LOCK) {
            if (built != null) {
                return built;
            }
            long start = System.nanoTime();
            int version = currentVersion();
            DataFixerBuilder builder = new DataFixerBuilder(version);
            FileFixerUpper.Builder fileBuilder = new FileFixerUpper.Builder(version);
            try {
                AddFixers.HANDLE.invokeExact(builder, fileBuilder);
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable e) {
                throw new IllegalStateException("Couldn't build Minecraft's data fixers", e);
            }
            DataFixerBuilder.Result result = builder.build();
            built = new Built(result, fileBuilder.build(result));
            LOGGER.info("Built Minecraft's data fixers in {} ms, to {}", (System.nanoTime() - start) / 1_000_000, reason);
            if (!TO_OPTIMIZE.isEmpty()) {
                optimize(result, Set.copyOf(TO_OPTIMIZE));
            }
            return built;
        }
    }

    /** Optimizes the fixer for some types on a thread of its own, as vanilla's {@code optimize} does. */
    private static CompletableFuture<?> optimize(DataFixerBuilder.Result result, Set<DSL.TypeReference> types) {
        if (types.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        return result.optimize(types, Executors.newSingleThreadExecutor(new ThreadFactoryBuilder()
                .setNameFormat("Datafixer Bootstrap #%d").setDaemon(true).setPriority(1).build()));
    }

    /** {@code DataFixers.addFixers}, which registers every schema and fix, found only when the fixer is built. */
    private static final class AddFixers {
        static final MethodHandle HANDLE;

        static {
            try {
                HANDLE = MethodHandles.privateLookupIn(DataFixers.class, MethodHandles.lookup()).findStatic(DataFixers.class, "addFixers",
                        MethodType.methodType(void.class, DataFixerBuilder.class, FileFixerUpper.Builder.class));
            } catch (ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }
    }

    /**
     * The data fixer the game gets. Data already at the version it's being upgraded to comes
     * back as it is, which is what vanilla's fixer does with it too; anything else, and any
     * schema lookup, goes to vanilla's fixer, built the first time.
     */
    private static final class Fixer implements DataFixer {
        @Override
        public <T> Dynamic<T> update(DSL.TypeReference type, Dynamic<T> input, int version, int newVersion) {
            if (version >= newVersion) {
                return input;
            }
            return build("upgrade " + type.typeName() + " from data version " + version).result().fixer().update(type, input, version, newVersion);
        }

        @Override
        public Schema getSchema(int key) {
            return build("look up a schema").result().fixer().getSchema(key);
        }
    }
}
