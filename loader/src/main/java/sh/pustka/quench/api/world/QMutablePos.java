package sh.pustka.quench.api.world;

import sh.pustka.quench.impl.adapter.PosAdapter;

/** A block position that changes in place, made with {@link QPos#mutable}. Each method returns the position itself. */
public interface QMutablePos extends QPos {
    default QMutablePos set(int x, int y, int z) {
        return PosAdapter.set(this, x, y, z);
    }

    default QMutablePos set(QPos pos) {
        return PosAdapter.set(this, pos.x(), pos.y(), pos.z());
    }

    /** One step that way. */
    default QMutablePos move(QDirection direction) {
        return PosAdapter.move(this, direction.dx(), direction.dy(), direction.dz());
    }

    default QMutablePos move(int dx, int dy, int dz) {
        return PosAdapter.move(this, dx, dy, dz);
    }
}
