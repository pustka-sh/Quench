package sh.pustka.quench.impl.content;

import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.redstone.Orientation;
import net.minecraft.world.phys.BlockHitResult;
import org.jspecify.annotations.Nullable;

import sh.pustka.quench.api.block.QBlockState;
import sh.pustka.quench.api.content.BlockBehavior;
import sh.pustka.quench.api.content.UseResult;
import sh.pustka.quench.api.entity.QEntity;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.world.QPos;
import sh.pustka.quench.api.world.QServerWorld;
import sh.pustka.quench.api.world.QWorld;

/**
 * A mod's block with properties or a {@link BlockBehavior}: Minecraft's {@code Block}, with the
 * methods a behavior can override handed to it in the API's types. When Minecraft renames or
 * reshapes these methods, this class changes, and mods' behaviors don't.
 */
public final class AdaptedBlock extends Block {
    /**
     * The properties for the block being made. Minecraft builds a block's states inside {@code Block}'s
     * constructor, before a subclass's fields are set, so they're handed over on the side.
     */
    private static final ThreadLocal<List<Property<?>>> MAKING = new ThreadLocal<>();

    private final @Nullable BlockBehavior original;
    /** The behavior, or while the tick profiler runs, a copy that times it; read once per call. */
    private volatile @Nullable BlockBehavior behavior;

    AdaptedBlock(BlockBehaviour.Properties settings, List<Property<?>> properties, @Nullable BlockBehavior behavior) {
        super(making(settings, properties));
        MAKING.remove();
        this.original = behavior;
        this.behavior = behavior;
    }

    /** Times the behavior into the counters, or with null puts the plain one back. */
    void time(TimedBehaviors.@Nullable Counters counters) {
        if (original != null) {
            behavior = counters == null ? original : new TimedBehaviors.Block(original, counters);
        }
    }

    private static BlockBehaviour.Properties making(BlockBehaviour.Properties settings, List<Property<?>> properties) {
        MAKING.set(properties);
        return settings;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        List<Property<?>> properties = MAKING.get();
        if (properties != null) {
            properties.forEach(builder::add);
        }
    }

    /** The state it's placed in, with the content file's values for its properties. */
    void defaultState(BlockState state) {
        registerDefaultState(state);
    }

    static InteractionResult vanilla(UseResult result) {
        return switch (result) {
            case PASS -> InteractionResult.PASS;
            case SUCCESS -> InteractionResult.SUCCESS;
            case CONSUME -> InteractionResult.CONSUME;
            case FAIL -> InteractionResult.FAIL;
        };
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hitResult) {
        BlockBehavior behavior = this.behavior;
        if (behavior == null) {
            return super.useWithoutItem(state, level, pos, player, hitResult);
        }
        return vanilla(behavior.use((QPlayer) (Object) player, (QWorld) (Object) level, (QPos) (Object) pos, (QBlockState) (Object) state));
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        BlockBehavior behavior = this.behavior;
        if (behavior != null && level instanceof ServerLevel) {
            behavior.placed((QServerWorld) (Object) level, (QPos) (Object) pos, (QBlockState) (Object) state, (QBlockState) (Object) oldState);
        }
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block block, @Nullable Orientation orientation, boolean movedByPiston) {
        super.neighborChanged(state, level, pos, block, orientation, movedByPiston);
        BlockBehavior behavior = this.behavior;
        if (behavior != null && level instanceof ServerLevel) {
            behavior.neighborChanged((QServerWorld) (Object) level, (QPos) (Object) pos, (QBlockState) (Object) state);
        }
    }

    @Override
    protected void randomTick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        BlockBehavior behavior = this.behavior;
        if (behavior != null) {
            behavior.randomTick((QServerWorld) (Object) level, (QPos) (Object) pos, (QBlockState) (Object) state);
        }
    }

    @Override
    public void stepOn(Level level, BlockPos pos, BlockState onState, Entity entity) {
        super.stepOn(level, pos, onState, entity);
        BlockBehavior behavior = this.behavior;
        if (behavior != null) {
            behavior.steppedOn((QWorld) (Object) level, (QPos) (Object) pos, (QBlockState) (Object) onState, (QEntity) (Object) entity);
        }
    }
}
