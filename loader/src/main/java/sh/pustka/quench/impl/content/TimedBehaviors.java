package sh.pustka.quench.impl.content;

import java.util.concurrent.atomic.LongAdder;

import sh.pustka.quench.api.block.QBlockState;
import sh.pustka.quench.api.content.BlockBehavior;
import sh.pustka.quench.api.content.ItemBehavior;
import sh.pustka.quench.api.content.UseResult;
import sh.pustka.quench.api.entity.QEntity;
import sh.pustka.quench.api.entity.QHand;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.item.QItemStack;
import sh.pustka.quench.api.world.QDirection;
import sh.pustka.quench.api.world.QPos;
import sh.pustka.quench.api.world.QServerWorld;
import sh.pustka.quench.api.world.QWorld;

/** Behaviors that add up how long the mod's own take, put in place only while the tick profiler runs. */
final class TimedBehaviors {
    private TimedBehaviors() {
    }

    /**
     * A mod's two counters: for calls in the server's worlds, and in the client's. Using a block or
     * an item, and stepping on a block, happen on both sides.
     */
    record Counters(LongAdder server, LongAdder client) {
        LongAdder in(QWorld world) {
            return world.isClient() ? client : server;
        }
    }

    record Block(BlockBehavior behavior, Counters counters) implements BlockBehavior {
        @Override
        public UseResult use(QPlayer player, QWorld world, QPos pos, QBlockState state) {
            long start = System.nanoTime();
            try {
                return behavior.use(player, world, pos, state);
            } finally {
                counters.in(world).add(System.nanoTime() - start);
            }
        }

        @Override
        public void placed(QServerWorld world, QPos pos, QBlockState state, QBlockState previous) {
            long start = System.nanoTime();
            try {
                behavior.placed(world, pos, state, previous);
            } finally {
                counters.server().add(System.nanoTime() - start);
            }
        }

        @Override
        public void neighborChanged(QServerWorld world, QPos pos, QBlockState state) {
            long start = System.nanoTime();
            try {
                behavior.neighborChanged(world, pos, state);
            } finally {
                counters.server().add(System.nanoTime() - start);
            }
        }

        @Override
        public void randomTick(QServerWorld world, QPos pos, QBlockState state) {
            long start = System.nanoTime();
            try {
                behavior.randomTick(world, pos, state);
            } finally {
                counters.server().add(System.nanoTime() - start);
            }
        }

        @Override
        public void steppedOn(QWorld world, QPos pos, QBlockState state, QEntity entity) {
            long start = System.nanoTime();
            try {
                behavior.steppedOn(world, pos, state, entity);
            } finally {
                counters.in(world).add(System.nanoTime() - start);
            }
        }
    }

    record Item(ItemBehavior behavior, Counters counters) implements ItemBehavior {
        @Override
        public UseResult use(QPlayer player, QWorld world, QItemStack stack, QHand hand) {
            long start = System.nanoTime();
            try {
                return behavior.use(player, world, stack, hand);
            } finally {
                counters.in(world).add(System.nanoTime() - start);
            }
        }

        @Override
        public UseResult useOn(QPlayer player, QWorld world, QItemStack stack, QHand hand, QPos pos, QDirection face) {
            long start = System.nanoTime();
            try {
                return behavior.useOn(player, world, stack, hand, pos, face);
            } finally {
                counters.in(world).add(System.nanoTime() - start);
            }
        }
    }
}
