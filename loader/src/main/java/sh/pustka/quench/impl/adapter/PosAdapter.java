package sh.pustka.quench.impl.adapter;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import sh.pustka.quench.api.world.QDirection;
import sh.pustka.quench.api.world.QMutablePos;
import sh.pustka.quench.api.world.QPos;

/** Positions are Minecraft's {@code BlockPos}, and mutable ones its {@code MutableBlockPos}. */
public final class PosAdapter {
    /** Minecraft's directions, in the order {@link QDirection} lists them; a test checks they match. */
    private static final Direction[] DIRECTIONS = Direction.values();
    private static final QDirection[] Q_DIRECTIONS = QDirection.values();

    private PosAdapter() {
    }

    static BlockPos vanilla(QPos pos) {
        return (BlockPos) (Object) pos;
    }

    static QPos api(BlockPos pos) {
        return (QPos) (Object) pos;
    }

    static Direction vanilla(QDirection direction) {
        return DIRECTIONS[direction.ordinal()];
    }

    static QDirection api(Direction direction) {
        return Q_DIRECTIONS[direction.ordinal()];
    }

    public static int x(QPos pos) {
        return vanilla(pos).getX();
    }

    public static int y(QPos pos) {
        return vanilla(pos).getY();
    }

    public static int z(QPos pos) {
        return vanilla(pos).getZ();
    }

    public static QPos offset(QPos pos, int dx, int dy, int dz) {
        return api(vanilla(pos).offset(dx, dy, dz));
    }

    public static QPos relative(QPos pos, QDirection direction, int steps) {
        return api(vanilla(pos).relative(vanilla(direction), steps));
    }

    public static QPos immutable(QPos pos) {
        return api(vanilla(pos).immutable());
    }

    public static QPos of(int x, int y, int z) {
        return api(new BlockPos(x, y, z));
    }

    public static QMutablePos mutable(int x, int y, int z) {
        return (QMutablePos) (Object) new BlockPos.MutableBlockPos(x, y, z);
    }

    public static QMutablePos set(QMutablePos pos, int x, int y, int z) {
        ((BlockPos.MutableBlockPos) (Object) pos).set(x, y, z);
        return pos;
    }

    public static QMutablePos move(QMutablePos pos, int dx, int dy, int dz) {
        ((BlockPos.MutableBlockPos) (Object) pos).move(dx, dy, dz);
        return pos;
    }
}
