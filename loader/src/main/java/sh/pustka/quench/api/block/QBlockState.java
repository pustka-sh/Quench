package sh.pustka.quench.api.block;

import java.util.List;

import sh.pustka.quench.api.QTag;
import sh.pustka.quench.impl.adapter.BlockStateAdapter;

/**
 * A block as it's placed: its kind plus the values of its properties, such as which way stairs face
 * or whether a lamp is lit. Every combination exists once, made as the game starts, so compare
 * states with {@code ==}, and changing a property gives another state rather than changing this one.
 */
public interface QBlockState {
    default QBlock block() {
        return BlockStateAdapter.block(this);
    }

    default boolean is(QBlock block) {
        return BlockStateAdapter.block(this) == block;
    }

    /** Whether its block is in the tag. */
    default boolean is(QTag<QBlock> tag) {
        return BlockStateAdapter.is(this, tag);
    }

    /** True for air, including cave air and void air. */
    default boolean isAir() {
        return BlockStateAdapter.isAir(this);
    }

    /** The light it gives off, 0 to 15: a torch gives 14. */
    default int lightEmission() {
        return BlockStateAdapter.lightEmission(this);
    }

    /** Whether it holds a fluid: water, lava, or a block that's waterlogged. */
    default boolean hasFluid() {
        return BlockStateAdapter.hasFluid(this);
    }

    /** Whether it can give off redstone power, as a lever, a button, a redstone torch or redstone dust can. */
    default boolean isPowerSource() {
        return BlockStateAdapter.isPowerSource(this);
    }

    /** Whether its block has the property. */
    default boolean has(QProperty<?> property) {
        return BlockStateAdapter.has(this, property);
    }

    /**
     * The property's value in this state.
     *
     * @throws IllegalArgumentException if its block doesn't have the property
     */
    default <T> T get(QProperty<T> property) {
        return BlockStateAdapter.get(this, property);
    }

    /**
     * The state of the same block with the property set to this value.
     *
     * @throws IllegalArgumentException if its block doesn't have the property, or the property can't take the value
     */
    default <T> QBlockState with(QProperty<T> property, T value) {
        return BlockStateAdapter.with(this, property, value);
    }

    /** The state with the property's next value, going back to the first after the last: a lamp's lit flips. */
    default QBlockState cycle(QProperty<?> property) {
        return BlockStateAdapter.cycle(this, property);
    }

    /** Its block's properties, such as {@code facing} and {@code half} for stairs. */
    default List<QProperty<?>> properties() {
        return BlockStateAdapter.properties(this);
    }
}
