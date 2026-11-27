package sh.pustka.rubies;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sh.pustka.quench.api.QTag;
import sh.pustka.quench.api.block.QBlock;
import sh.pustka.quench.api.block.QBlockState;
import sh.pustka.quench.api.block.QProperty;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.event.Listen;
import sh.pustka.quench.api.event.player.BlockBrokenEvent;
import sh.pustka.quench.api.item.QItem;
import sh.pustka.quench.api.item.QItemStack;
import sh.pustka.quench.api.work.Workers;
import sh.pustka.quench.api.world.QPos;
import sh.pustka.quench.api.world.QServerWorld;
import sh.pustka.quench.api.world.WorldSnapshot;

/**
 * The ruby axe fells whole trees: breaking a log with it breaks every log of the same kind joined
 * to it, as long as leaves grew on them, so a house of logs stays standing. Finding the tree runs
 * on one of Quench's worker threads, over a snapshot of the blocks around it, and the logs are
 * broken back on the server thread, each wearing the axe as one use.
 */
public final class TreeFelling {
    static final Logger LOGGER = LoggerFactory.getLogger("Rubies");
    /** The most logs one swing fells: more than the biggest jungle tree has. */
    static final int MOST_LOGS = 256;
    /** How far from the broken log a tree may reach, sideways and up. */
    private static final int REACH = 12;
    private static final int HEIGHT = 40;
    /** A tree has at least this many leaves that grew next to its logs; a building of logs has none. */
    private static final int LEAVES_NEEDED = 4;
    private static final QTag<QBlock> LOGS = QTag.block("minecraft:logs");
    private static final QTag<QBlock> LEAVES = QTag.block("minecraft:leaves");
    private static QItem rubyAxe;

    private TreeFelling() {
    }

    static QItem rubyAxe() {
        if (rubyAxe == null) {
            rubyAxe = QItem.of("rubies:ruby_axe");
        }
        return rubyAxe;
    }

    @Listen
    static void onBlockBroken(BlockBrokenEvent event) {
        QPlayer player = event.player();
        if (!player.mainHandItem().is(rubyAxe()) || !event.state().is(LOGS)) {
            return;
        }
        QServerWorld world = (QServerWorld) player.world();
        QPos start = event.pos();
        QBlock log = event.state().block();
        WorldSnapshot area = world.snapshot(start.offset(-REACH, -2, -REACH), start.offset(REACH, HEIGHT, REACH));
        Workers.submit(() -> findTree(area, start, log))
                .thenOnMain(tree -> fell(player, world, log, tree));
    }

    /**
     * On a worker: the logs joined to the broken one, corners included, nearest first. None if
     * fewer than {@link #LEAVES_NEEDED} leaves that grew there touch them.
     */
    static List<QPos> findTree(WorldSnapshot area, QPos start, QBlock log) {
        List<QPos> logs = new ArrayList<>();
        Set<QPos> seen = new HashSet<>();
        ArrayDeque<QPos> next = new ArrayDeque<>();
        seen.add(start);
        next.add(start);
        int grownLeaves = 0;
        while (!next.isEmpty() && logs.size() < MOST_LOGS) {
            QPos pos = next.poll();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        QPos near = pos.offset(dx, dy, dz);
                        if (!area.contains(near.x(), near.y(), near.z()) || !seen.add(near)) {
                            continue;
                        }
                        QBlockState state = area.blockState(near);
                        if (state.is(log)) {
                            logs.add(near);
                            next.add(near);
                        } else if (state.is(LEAVES) && grewThere(state)) {
                            grownLeaves++;
                        }
                    }
                }
            }
        }
        return grownLeaves >= LEAVES_NEEDED ? logs : List.of();
    }

    /** Leaves that grew with a tree, not ones a player placed, which Minecraft marks persistent. */
    private static boolean grewThere(QBlockState leaves) {
        Optional<QProperty<?>> persistent = QProperty.of(leaves.block(), "persistent");
        return persistent.isEmpty() || Boolean.FALSE.equals(leaves.get(persistent.get()));
    }

    /** Back on the server thread: breaks the tree's logs while the player still holds the axe. */
    private static void fell(QPlayer player, QServerWorld world, QBlock log, List<QPos> tree) {
        int felled = 0;
        for (QPos pos : tree) {
            QItemStack axe = player.mainHandItem();
            // They may have switched items, or the axe may have just worn out
            if (!player.isAlive() || !axe.is(rubyAxe())) {
                break;
            }
            // The world may have changed since the snapshot
            if (world.blockState(pos).is(log) && world.breakBlock(pos, true)) {
                axe.damage(1, player);
                felled++;
            }
        }
        if (RubiesDemo.ON) {
            QItemStack axe = player.mainHandItem();
            LOGGER.info("Demo: the ruby axe felled {} more logs of {} for {}; it has {} of {} uses left", felled, log.id(), player.name(),
                    axe.is(rubyAxe()) ? axe.maxDamage() - axe.damage() : 0, axe.is(rubyAxe()) ? axe.maxDamage() : 0);
        }
    }
}
