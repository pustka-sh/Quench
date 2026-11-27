package sh.pustka.rubies;

import sh.pustka.quench.api.QTag;
import sh.pustka.quench.api.block.QBlock;
import sh.pustka.quench.api.block.QBlockState;
import sh.pustka.quench.api.block.QProperty;
import sh.pustka.quench.api.entity.QHand;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.event.Listen;
import sh.pustka.quench.api.event.player.PlayerJoinEvent;
import sh.pustka.quench.api.item.QItemStack;
import sh.pustka.quench.api.world.QDirection;
import sh.pustka.quench.api.world.QPos;
import sh.pustka.quench.api.world.QServerWorld;
import sh.pustka.quench.api.world.WorldSnapshot;

/**
 * {@code -Drubies.demo=fell}, for trying the mod without playing: each player who joins gets a ruby
 * axe and breaks the nearest tree's trunk with it, and a lit ruby lamp and a block of ruby appear
 * beside them.
 */
final class RubiesDemo {
    static final boolean ON = "fell".equals(System.getProperty("rubies.demo"));
    private static final QTag<QBlock> LOGS = QTag.block("minecraft:logs");

    private RubiesDemo() {
    }

    @Listen
    static void onPlayerJoin(PlayerJoinEvent event) {
        if (!ON) {
            return;
        }
        QPlayer player = event.player();
        QServerWorld world = (QServerWorld) player.world();
        player.setItemInHand(QHand.MAIN_HAND, QItemStack.of(TreeFelling.rubyAxe(), 1));
        QBlockState lamp = QBlock.of("rubies:ruby_lamp").defaultState();
        world.setBlockState(player.blockPos().relative(QDirection.WEST, 2), lamp.cycle(QProperty.of(lamp.block(), "lit").orElseThrow()));
        world.setBlockState(player.blockPos().relative(QDirection.EAST, 2), QBlock.of("rubies:ruby_block").defaultState());
        QPos trunk = nearestTrunk(world, player.blockPos());
        if (trunk == null) {
            TreeFelling.LOGGER.info("Demo: no tree near {}", player.name());
            return;
        }
        TreeFelling.LOGGER.info("Demo: {} breaks the {} at ({}, {}, {}) with a ruby axe", player.name(), world.blockState(trunk).block().id(),
                trunk.x(), trunk.y(), trunk.z());
        player.breakBlock(trunk);
    }

    /** The nearest log with another log on it, a tree's trunk, within 24 blocks. */
    private static QPos nearestTrunk(QServerWorld world, QPos at) {
        WorldSnapshot area = world.snapshot(at.offset(-24, -8, -24), at.offset(24, 24, 24));
        QPos nearest = null;
        long best = Long.MAX_VALUE;
        for (int x = at.x() - 24; x <= at.x() + 24; x++) {
            for (int y = at.y() - 8; y < at.y() + 24; y++) {
                for (int z = at.z() - 24; z <= at.z() + 24; z++) {
                    if (area.blockState(x, y, z).is(LOGS) && area.blockState(x, y + 1, z).is(LOGS)) {
                        long distance = (long) (x - at.x()) * (x - at.x()) + (long) (y - at.y()) * (y - at.y()) + (long) (z - at.z()) * (z - at.z());
                        if (distance < best) {
                            best = distance;
                            nearest = QPos.of(x, y, z);
                        }
                    }
                }
            }
        }
        return nearest;
    }
}
