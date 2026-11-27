package sh.pustka.quench.impl.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import sh.pustka.quench.api.client.TooltipImage;
import sh.pustka.quench.api.event.Priority;
import sh.pustka.quench.api.event.client.HudBarEvent;

/**
 * The HUD bar events as the patched {@code Hud} fires them, without Minecraft: the hooks take the
 * positions vanilla passes, and a null graphics, which only drawing would need.
 */
class ClientEventsTest {
    static final List<String> SEEN = new ArrayList<>();
    static boolean cancel;

    @AfterEach
    void unbind() {
        Events.bind(List.of(), true, getClass().getClassLoader());
        SEEN.clear();
        cancel = false;
    }

    private static void bind() {
        Events.bind(List.of(
                new Events.Entry("alpha", "Alpha", Listeners.class.getName() + ".before", HudBarEvent.Pre.class.getName(), Priority.NORMAL, false),
                new Events.Entry("alpha", "Alpha", Listeners.class.getName() + ".after", HudBarEvent.Post.class.getName(), Priority.NORMAL, false)),
                true, ClientEventsTest.class.getClassLoader());
    }

    @Test
    void eachBarSaysWhereItsIconsAre() {
        bind();

        // As vanilla calls them with a 427 by 240 GUI: hearts from x 122, food back from x 304, both at y 201
        assertFalse(ClientHooks.healthBarStart(null, 122, 201, 10));
        ClientHooks.healthBarEnd(null, 122, 201, 10);
        assertFalse(ClientHooks.foodBarStart(null, 304, 201));
        ClientHooks.foodBarEnd(null, 304, 201);

        assertEquals(List.of("before HEALTH 122-203 at 201, rows 10", "after HEALTH 122-203 at 201, rows 10",
                "before FOOD 223-304 at 201, rows 10", "after FOOD 223-304 at 201, rows 10"), SEEN);
    }

    @Test
    void cancellingBeforeLeavesTheBarOutAndStillFiresAfter() {
        bind();
        cancel = true;

        assertTrue(ClientHooks.healthBarStart(null, 122, 201, 7), "the patch returns at once, without drawing the hearts");

        assertEquals(List.of("before HEALTH 122-203 at 201, rows 7", "after HEALTH 122-203 at 201, rows 7"), SEEN);
    }

    @Test
    void tooltipLinesAndImagesKeepTheirOrder() {
        ClientEvents.Tooltip event = new ClientEvents.Tooltip();
        TooltipImage image = (canvas, x, y) -> {};

        event.add("first");
        event.addImage(20, 9, image);
        event.add("second", 0xFFAA00);

        assertEquals(List.of(new ClientEvents.Line("first", 0xAAAAAA), new ClientEvents.Image(20, 9, image), new ClientEvents.Line("second", 0xFFAA00)),
                event.added);
        assertThrows(IllegalArgumentException.class, () -> event.addImage(-1, 9, image));
    }

    static final class Listeners {
        static void before(HudBarEvent.Pre event) {
            SEEN.add(describe("before", event));
            if (cancel) {
                event.cancel();
            }
        }

        static void after(HudBarEvent.Post event) {
            SEEN.add(describe("after", event));
        }

        private static String describe(String when, HudBarEvent event) {
            return when + " " + event.bar() + " " + event.left() + "-" + event.right() + " at " + event.top() + ", rows " + event.rowHeight();
        }
    }
}
