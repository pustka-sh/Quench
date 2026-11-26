package sh.pustka.quench.api.world;

/** The six directions a block faces or neighbors lie in, in the order Minecraft numbers them. */
public enum QDirection {
    DOWN(0, -1, 0),
    UP(0, 1, 0),
    NORTH(0, 0, -1),
    SOUTH(0, 0, 1),
    WEST(-1, 0, 0),
    EAST(1, 0, 0);

    private static final QDirection[] VALUES = values();

    private final int dx;
    private final int dy;
    private final int dz;

    QDirection(int dx, int dy, int dz) {
        this.dx = dx;
        this.dy = dy;
        this.dz = dz;
    }

    /** How far one step this way moves along x: -1, 0 or 1. East is +x. */
    public int dx() {
        return dx;
    }

    /** How far one step this way moves along y. Up is +y. */
    public int dy() {
        return dy;
    }

    /** How far one step this way moves along z. South is +z. */
    public int dz() {
        return dz;
    }

    public QDirection opposite() {
        return VALUES[ordinal() ^ 1];
    }

    /** North, south, east or west. */
    public boolean isHorizontal() {
        return dy == 0;
    }
}
