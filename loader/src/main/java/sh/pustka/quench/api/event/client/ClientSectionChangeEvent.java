package sh.pustka.quench.api.event.client;

import sh.pustka.quench.api.event.Event;
import sh.pustka.quench.api.world.QWorld;

/**
 * A 16-block section of the client's world changed, so anything worked out from it is out of date:
 * a block in it or next to it changed, its light did, or the chunk holding it arrived. It fires as
 * Minecraft marks the section to be drawn again, on the client's main thread, and often while chunks
 * load: note the section, and redo the work later, such as on a worker.
 */
public interface ClientSectionChangeEvent extends Event {
    QWorld world();

    /** The section's coordinates: a block's, divided by 16 and rounded down. */
    int sectionX();

    int sectionY();

    int sectionZ();
}
