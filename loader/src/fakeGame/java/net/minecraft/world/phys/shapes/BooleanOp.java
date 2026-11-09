package net.minecraft.world.phys.shapes;

public interface BooleanOp {
    BooleanOp ONLY_SECOND = (first, second) -> second;

    boolean apply(boolean first, boolean second);
}
