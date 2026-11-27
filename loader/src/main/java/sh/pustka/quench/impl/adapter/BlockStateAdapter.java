package sh.pustka.quench.impl.adapter;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

import sh.pustka.quench.api.QTag;
import sh.pustka.quench.api.block.QBlock;
import sh.pustka.quench.api.block.QBlockState;
import sh.pustka.quench.api.block.QProperty;

/** Block states are Minecraft's {@code BlockState}s. */
public final class BlockStateAdapter {
    private BlockStateAdapter() {
    }

    static BlockState vanilla(QBlockState state) {
        return (BlockState) (Object) state;
    }

    static QBlockState api(BlockState state) {
        return (QBlockState) (Object) state;
    }

    public static QBlock block(QBlockState state) {
        return BlockAdapter.api(vanilla(state).getBlock());
    }

    public static boolean is(QBlockState state, QTag<QBlock> tag) {
        return vanilla(state).is(TagAdapter.blockTag(tag));
    }

    public static boolean isAir(QBlockState state) {
        return vanilla(state).isAir();
    }

    public static int lightEmission(QBlockState state) {
        return vanilla(state).getLightEmission();
    }

    public static boolean hasFluid(QBlockState state) {
        return !vanilla(state).getFluidState().isEmpty();
    }

    public static boolean isPowerSource(QBlockState state) {
        return vanilla(state).isSignalSource();
    }

    public static boolean has(QBlockState state, QProperty<?> property) {
        return vanilla(state).hasProperty(PropertyAdapter.view(property).vanilla());
    }

    public static <T> T get(QBlockState state, QProperty<T> property) {
        return PropertyAdapter.view(property).get(vanilla(state));
    }

    public static <T> QBlockState with(QBlockState state, QProperty<T> property, T value) {
        return api(PropertyAdapter.view(property).with(vanilla(state), value));
    }

    public static QBlockState cycle(QBlockState state, QProperty<?> property) {
        return api(PropertyAdapter.view(property).cycle(vanilla(state)));
    }

    public static List<QProperty<?>> properties(QBlockState state) {
        List<QProperty<?>> properties = new ArrayList<>();
        for (Property<?> property : vanilla(state).getProperties()) {
            properties.add(PropertyAdapter.view(property));
        }
        return List.copyOf(properties);
    }
}
