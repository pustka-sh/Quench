package net.minecraft.world.phys.shapes;

/** Counts its checks, so tests can see which ones were reused. */
public class Shapes {
    public static int joins;

    public static boolean joinIsNotEmpty(VoxelShape first, VoxelShape second, BooleanOp op) {
        joins++;
        return first == second;
    }
}
