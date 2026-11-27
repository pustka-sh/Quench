package sh.pustka.quench.api.event.client;

import sh.pustka.quench.api.client.HudCanvas;
import sh.pustka.quench.api.client.QClient;
import sh.pustka.quench.api.event.Cancellable;
import sh.pustka.quench.api.event.Event;

/**
 * Around one of the status bars above the hotbar, as Minecraft draws it: draw under it in
 * {@link Pre} and over it in {@link Post}, lined up with its icons. A bar Minecraft leaves out
 * doesn't fire, such as food in creative mode or while riding a horse, or any bar while F1 hides
 * the HUD.
 *
 * <p>Each bar is 10 icons across, 9 pixels wide and 8 apart, so 81 pixels from {@link #left()} to
 * {@link #right()}. Hearts fill from the left, and food from the right.
 */
public interface HudBarEvent extends Event {
    enum Bar {
        HEALTH,
        FOOD
    }

    QClient client();

    HudCanvas canvas();

    Bar bar();

    /** The left edge of the bar's icons. */
    int left();

    /** The right edge of the bar's icons. */
    int right();

    /** The top of the bar's icons, or of its first row: more hearts take more rows, above it. */
    int top();

    /** How far apart rows of hearts are, which gets less as there are more of them; 10 for a bar with one row. */
    int rowHeight();

    /** Before Minecraft draws the bar. Cancelling it leaves the bar out, for a mod that draws its own. */
    interface Pre extends HudBarEvent, Cancellable {
    }

    /** After Minecraft drew the bar, or after a cancelled {@link Pre} left it out. */
    interface Post extends HudBarEvent {
    }
}
