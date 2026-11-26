package sh.pustka.quench.impl.content;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

import sh.pustka.quench.api.content.ItemBehavior;
import sh.pustka.quench.api.content.UseResult;
import sh.pustka.quench.api.entity.QHand;
import sh.pustka.quench.api.entity.QPlayer;
import sh.pustka.quench.api.item.QItemStack;
import sh.pustka.quench.api.world.QDirection;
import sh.pustka.quench.api.world.QPos;
import sh.pustka.quench.api.world.QWorld;

/** A mod's item with an {@link ItemBehavior}: Minecraft's {@code Item}, with its use methods handed to the behavior. */
public final class AdaptedItem extends Item {
    private static final QDirection[] DIRECTIONS = QDirection.values();

    private final ItemBehavior behavior;

    AdaptedItem(Item.Properties properties, ItemBehavior behavior) {
        super(properties);
        this.behavior = behavior;
    }

    private static QHand hand(InteractionHand hand) {
        return hand == InteractionHand.MAIN_HAND ? QHand.MAIN_HAND : QHand.OFF_HAND;
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        UseResult result = behavior.use((QPlayer) (Object) player, (QWorld) (Object) level, (QItemStack) (Object) player.getItemInHand(hand), hand(hand));
        return result == UseResult.PASS ? super.use(level, player, hand) : AdaptedBlock.vanilla(result);
    }

    /** Dispensers use some items on blocks with no player; those go to vanilla's own behavior. */
    @Override
    public InteractionResult useOn(UseOnContext context) {
        Player player = context.getPlayer();
        if (player == null) {
            return super.useOn(context);
        }
        UseResult result = behavior.useOn((QPlayer) (Object) player, (QWorld) (Object) context.getLevel(), (QItemStack) (Object) context.getItemInHand(),
                hand(context.getHand()), (QPos) (Object) context.getClickedPos(), DIRECTIONS[context.getClickedFace().ordinal()]);
        return result == UseResult.PASS ? super.useOn(context) : AdaptedBlock.vanilla(result);
    }
}
