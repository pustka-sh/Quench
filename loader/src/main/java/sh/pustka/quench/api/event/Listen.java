package sh.pustka.quench.api.event;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a listener: a {@code static void} method with one parameter, the event it listens to.
 *
 * <pre>{@code
 * @Listen
 * static void onTick(ServerTickEvent.End event) { ... }
 * }</pre>
 *
 * <p>Tongs finds these as the mod builds and lists them in its {@code quench.mod.json}, so Quench
 * never looks through a mod's classes for them. The method can be private. Its class is loaded the
 * first time it's needed, and only on the side its event fires on: a listener for a client event
 * never loads on a dedicated server.
 */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.METHOD)
public @interface Listen {
    /** When it runs among the event's listeners; the same priority runs in mod load order. */
    Priority priority() default Priority.NORMAL;

    /** Whether it still runs once an earlier listener has cancelled the event. Only for {@link Cancellable} events. */
    boolean receiveCancelled() default false;
}
