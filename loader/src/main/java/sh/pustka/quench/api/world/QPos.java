package sh.pustka.quench.api.world;

import sh.pustka.quench.impl.adapter.PosAdapter;

/**
 * A block's position: whole-number x, y and z. Minecraft's own block positions are QPos, so events
 * hand them over as they are. Positions compare by their coordinates with {@code equals}.
 *
 * <p>Most positions never change. A {@link QMutablePos} does, so keep {@link #immutable()} of one
 * rather than the position itself.
 */
public interface QPos {
    default int x() {
        return PosAdapter.x(this);
    }

    default int y() {
        return PosAdapter.y(this);
    }

    default int z() {
        return PosAdapter.z(this);
    }

    /** The position this far away along each axis. */
    default QPos offset(int dx, int dy, int dz) {
        return PosAdapter.offset(this, dx, dy, dz);
    }

    /** The neighbor on that side. */
    default QPos relative(QDirection direction) {
        return PosAdapter.relative(this, direction, 1);
    }

    /** The position that many steps that way. */
    default QPos relative(QDirection direction, int steps) {
        return PosAdapter.relative(this, direction, steps);
    }

    default QPos above() {
        return PosAdapter.relative(this, QDirection.UP, 1);
    }

    default QPos below() {
        return PosAdapter.relative(this, QDirection.DOWN, 1);
    }

    /** This position as one that never changes: itself, unless it's a {@link QMutablePos}. */
    default QPos immutable() {
        return PosAdapter.immutable(this);
    }

    /** The squared straight-line distance between the two positions' corners. */
    default long distanceSquared(QPos other) {
        long dx = x() - other.x();
        long dy = y() - other.y();
        long dz = z() - other.z();
        return dx * dx + dy * dy + dz * dz;
    }

    static QPos of(int x, int y, int z) {
        return PosAdapter.of(x, y, z);
    }

    /** A position to move around without making a new one each step, such as for scanning an area. */
    static QMutablePos mutable(int x, int y, int z) {
        return PosAdapter.mutable(x, y, z);
    }
}
