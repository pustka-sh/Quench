package sh.pustka.quench.api.item;

import java.util.List;

import sh.pustka.quench.api.QId;

/**
 * What eating an item does, from {@link QItemStack#food()}: the food and saturation it gives, and
 * the effects it may give, such as hunger from rotten flesh.
 *
 * @param nutrition    the food it gives: the bar holds 20, and each drumstick is 2
 * @param saturation   the saturation it gives, which is spent before food
 * @param canAlwaysEat whether it can be eaten with a full food bar, as a golden apple can
 * @param effects      the effects eating it may give
 */
public record QFood(int nutrition, float saturation, boolean canAlwaysEat, List<Effect> effects) {
    public QFood {
        effects = List.copyOf(effects);
    }

    /** Whether any effect it may give is harmful: Minecraft shows the food bar green while hunger from one lasts. */
    public boolean isHarmful() {
        for (Effect effect : effects) {
            if (effect.harmful()) {
                return true;
            }
        }
        return false;
    }

    /**
     * An effect eating it may give.
     *
     * @param effect    which, such as {@code minecraft:regeneration}
     * @param ticks     how long it lasts, 20 to a second
     * @param amplifier how strong it is: 0 for level I, 1 for level II
     * @param chance    how likely eating gives it, 0 to 1
     * @param harmful   whether it harms, as poison and hunger do
     */
    public record Effect(QId effect, int ticks, int amplifier, float chance, boolean harmful) {
    }
}
