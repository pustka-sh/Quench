package sh.pustka.quench.impl.event;

import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

import sh.pustka.quench.api.block.QBlockState;
import sh.pustka.quench.api.entity.QHand;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.event.player.BlockBreakEvent;
import sh.pustka.quench.api.event.player.BlockBrokenEvent;
import sh.pustka.quench.api.event.player.BlockUseEvent;
import sh.pustka.quench.api.event.player.ItemUseEvent;
import sh.pustka.quench.api.item.QItemStack;
import sh.pustka.quench.api.world.QPos;
import sh.pustka.quench.api.world.QServerWorld;

/** Players' block and item events, which Quench's patches fire from {@code ServerPlayerGameMode} on the server thread. */
public final class InteractionHooks {
    static volatile Dispatcher<Break> blockBreak;
    static volatile Dispatcher<Broken> blockBroken;
    static volatile Dispatcher<Use> blockUse;
    static volatile Dispatcher<ItemUse> itemUse;
    /**
     * The player breaking a block, from {@link #playerWillDestroy} to {@link #destroyed} within one
     * {@code destroyBlock}. Only the server thread breaks blocks for players, and a listener's own
     * breaks finish before the next call to either, so one field is enough.
     */
    private static Player breaker;

    private InteractionHooks() {
    }

    /**
     * Takes the place of {@code destroyBlock}'s call to {@code Block.playerWillDestroy}, which comes
     * after vanilla's own checks: fires {@link BlockBreakEvent}, then makes the call. A null return,
     * which vanilla never gives, tells the patched {@code destroyBlock} to return false, as it does
     * when the player can't break the block; its caller then resends the block to the client.
     */
    public static BlockState playerWillDestroy(Block block, Level level, BlockPos pos, BlockState state, Player player) {
        Dispatcher<Break> dispatcher = blockBreak;
        if (dispatcher != null && level instanceof ServerLevel) {
            Break event = dispatcher.acquire();
            event.player = (QPlayer) (Object) player;
            event.world = (QServerWorld) (Object) level;
            event.pos = (QPos) (Object) pos;
            event.state = (QBlockState) (Object) state;
            if (dispatcher.fire(event)) {
                breaker = null;
                resendBlockEntity(level, pos, player);
                return null;
            }
        }
        breaker = player;
        return block.playerWillDestroy(level, pos, state, player);
    }

    /** Vanilla resends the block's state when a break fails; a block entity's data, such as a sign's text, needs its own packet. */
    private static void resendBlockEntity(Level level, BlockPos pos, Player player) {
        BlockEntity blockEntity = level.getBlockEntity(pos);
        if (blockEntity != null && player instanceof ServerPlayer serverPlayer) {
            Packet<ClientGamePacketListener> packet = blockEntity.getUpdatePacket();
            if (packet != null) {
                serverPlayer.connection.send(packet);
            }
        }
    }

    /** Takes the place of {@code destroyBlock}'s call to {@code Block.destroy}, made once the block is gone: makes it, then fires {@link BlockBrokenEvent}. */
    public static void destroyed(Block block, LevelAccessor level, BlockPos pos, BlockState state) {
        block.destroy(level, pos, state);
        Player player = breaker;
        breaker = null;
        Dispatcher<Broken> dispatcher = blockBroken;
        if (dispatcher != null && player != null && level instanceof ServerLevel) {
            Broken event = dispatcher.acquire();
            event.player = (QPlayer) (Object) player;
            event.world = (QServerWorld) (Object) level;
            event.pos = (QPos) (Object) pos;
            event.state = (QBlockState) (Object) state;
            dispatcher.fire(event);
        }
    }

    /** At the start of {@code ServerPlayerGameMode.useItemOn}: null lets vanilla go on, anything else is returned. */
    public static InteractionResult useItemOn(ServerPlayer player, Level level, ItemStack stack, InteractionHand hand, BlockHitResult hit) {
        Dispatcher<Use> dispatcher = blockUse;
        if (dispatcher == null) {
            return null;
        }
        Use event = dispatcher.acquire();
        BlockPos pos = hit.getBlockPos();
        event.player = (QPlayer) (Object) player;
        event.world = (QServerWorld) (Object) level;
        event.pos = (QPos) (Object) pos;
        event.state = (QBlockState) (Object) level.getBlockState(pos);
        event.stack = (QItemStack) (Object) stack;
        event.hand = hand == InteractionHand.MAIN_HAND ? QHand.MAIN_HAND : QHand.OFF_HAND;
        return dispatcher.fire(event) ? InteractionResult.FAIL : null;
    }

    /** At the start of {@code ServerPlayerGameMode.useItem}: null lets vanilla go on, anything else is returned. */
    public static InteractionResult useItem(ServerPlayer player, Level level, ItemStack stack, InteractionHand hand) {
        Dispatcher<ItemUse> dispatcher = itemUse;
        if (dispatcher == null) {
            return null;
        }
        ItemUse event = dispatcher.acquire();
        event.player = (QPlayer) (Object) player;
        event.world = (QServerWorld) (Object) level;
        event.stack = (QItemStack) (Object) stack;
        event.hand = hand == InteractionHand.MAIN_HAND ? QHand.MAIN_HAND : QHand.OFF_HAND;
        return dispatcher.fire(event) ? InteractionResult.FAIL : null;
    }

    static final class Break extends EventImpl.CancellableImpl implements BlockBreakEvent {
        QPlayer player;
        QServerWorld world;
        QPos pos;
        QBlockState state;

        @Override
        public QPlayer player() {
            return player;
        }

        @Override
        public QServerWorld world() {
            return world;
        }

        @Override
        public QPos pos() {
            return pos;
        }

        @Override
        public QBlockState state() {
            return state;
        }

        @Override
        protected void clear() {
            player = null;
            world = null;
            pos = null;
            state = null;
        }
    }

    static final class Broken extends EventImpl implements BlockBrokenEvent {
        QPlayer player;
        QServerWorld world;
        QPos pos;
        QBlockState state;

        @Override
        public QPlayer player() {
            return player;
        }

        @Override
        public QServerWorld world() {
            return world;
        }

        @Override
        public QPos pos() {
            return pos;
        }

        @Override
        public QBlockState state() {
            return state;
        }

        @Override
        protected void clear() {
            player = null;
            world = null;
            pos = null;
            state = null;
        }
    }

    static final class Use extends EventImpl.CancellableImpl implements BlockUseEvent {
        QPlayer player;
        QServerWorld world;
        QPos pos;
        QBlockState state;
        QItemStack stack;
        QHand hand;

        @Override
        public QPlayer player() {
            return player;
        }

        @Override
        public QServerWorld world() {
            return world;
        }

        @Override
        public QPos pos() {
            return pos;
        }

        @Override
        public QBlockState state() {
            return state;
        }

        @Override
        public QItemStack stack() {
            return stack;
        }

        @Override
        public QHand hand() {
            return hand;
        }

        @Override
        protected void clear() {
            player = null;
            world = null;
            pos = null;
            state = null;
            stack = null;
        }
    }

    static final class ItemUse extends EventImpl.CancellableImpl implements ItemUseEvent {
        QPlayer player;
        QServerWorld world;
        QItemStack stack;
        QHand hand;

        @Override
        public QPlayer player() {
            return player;
        }

        @Override
        public QServerWorld world() {
            return world;
        }

        @Override
        public QItemStack stack() {
            return stack;
        }

        @Override
        public QHand hand() {
            return hand;
        }

        @Override
        protected void clear() {
            player = null;
            world = null;
            stack = null;
        }
    }
}
