package sh.pustka.quench.impl.adapter;

import java.util.List;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.block.QBlockState;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.server.QServer;
import sh.pustka.quench.api.world.QDifficulty;
import sh.pustka.quench.api.world.QPos;
import sh.pustka.quench.api.world.QServerWorld;
import sh.pustka.quench.api.world.QWorld;

/** Worlds are Minecraft's {@code Level}s, and the server's its {@code ServerLevel}s. */
public final class WorldAdapter {
    private WorldAdapter() {
    }

    static Level vanilla(QWorld world) {
        return (Level) (Object) world;
    }

    static ServerLevel vanilla(QServerWorld world) {
        return (ServerLevel) (Object) world;
    }

    public static boolean isClient(QWorld world) {
        return vanilla(world).isClientSide();
    }

    public static QId dimension(QWorld world) {
        return IdAdapter.api(vanilla(world).dimension().identifier());
    }

    public static QBlockState blockState(QWorld world, QPos pos) {
        return BlockStateAdapter.api(vanilla(world).getBlockState(PosAdapter.vanilla(pos)));
    }

    public static boolean isLoaded(QWorld world, QPos pos) {
        return vanilla(world).isLoaded(PosAdapter.vanilla(pos));
    }

    public static int blockLight(QWorld world, QPos pos) {
        return vanilla(world).getBrightness(LightLayer.BLOCK, PosAdapter.vanilla(pos));
    }

    public static int skyLight(QWorld world, QPos pos) {
        return vanilla(world).getBrightness(LightLayer.SKY, PosAdapter.vanilla(pos));
    }

    public static long gameTime(QWorld world) {
        return vanilla(world).getGameTime();
    }

    public static QId biome(QWorld world, QPos pos) {
        return IdAdapter.api(vanilla(world).getBiome(PosAdapter.vanilla(pos)).unwrapKey().orElseThrow().identifier());
    }

    /** Every player is a QPlayer, so Minecraft's own list is handed over as it is. */
    @SuppressWarnings("unchecked")
    public static List<? extends QPlayer> players(QWorld world) {
        return (List<? extends QPlayer>) (List<?>) vanilla(world).players();
    }

    public static QServer server(QServerWorld world) {
        return ServerAdapter.api(vanilla(world).getServer());
    }

    public static boolean setBlockState(QServerWorld world, QPos pos, QBlockState state) {
        return vanilla(world).setBlock(PosAdapter.vanilla(pos), BlockStateAdapter.vanilla(state), Block.UPDATE_ALL);
    }

    public static boolean breakBlock(QServerWorld world, QPos pos, boolean drops) {
        return vanilla(world).destroyBlock(PosAdapter.vanilla(pos), drops);
    }

    public static QDifficulty difficulty(QWorld world) {
        return switch (vanilla(world).getDifficulty()) {
            case PEACEFUL -> QDifficulty.PEACEFUL;
            case EASY -> QDifficulty.EASY;
            case NORMAL -> QDifficulty.NORMAL;
            case HARD -> QDifficulty.HARD;
        };
    }

    public static int minY(QWorld world) {
        return vanilla(world).getMinY();
    }

    public static int maxY(QWorld world) {
        return vanilla(world).getMaxY();
    }

    public static boolean isHardcore(QWorld world) {
        return vanilla(world).getLevelData().isHardcore();
    }
}
