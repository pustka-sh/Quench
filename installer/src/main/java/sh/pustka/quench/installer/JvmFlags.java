package sh.pustka.quench.installer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * The JVM flags the installer sets. Each one is measured with the benchmark before it goes in,
 * against what the game gets anyway.
 *
 * <p>The official launcher already gives every 26.3 installation Mojang's own defaults from the
 * version JSON's {@code default-user-jvm} arguments: {@code -Xms2G -Xmx4G}, compact object headers,
 * AlwaysPreTouch, string deduplication and ZGC (G1 on Windows before 10.0.17134). The benchmark's
 * client runs use the same, so they are the baseline every flag here is compared against.
 */
final class JvmFlags {
    /** Mojang's defaults for 26.3, as the official launcher applies them on current systems. */
    static final List<String> VANILLA_CLIENT = Collections.unmodifiableList(Arrays.asList(
            "-XX:+UseCompactObjectHeaders", "-XX:+AlwaysPreTouch", "-XX:+UseStringDeduplication", "-XX:+UseZGC"));
    static final int VANILLA_MIN_HEAP_MB = 2048;
    static final int VANILLA_MAX_HEAP_MB = 4096;

    private JvmFlags() {
    }

    /**
     * The JVM arguments for the official launcher's Quench installation, or null to leave them
     * unset, so the launcher applies Mojang's defaults.
     */
    static String launcherJavaArgs() {
        return null;
    }

    /**
     * What the server's start scripts pass besides {@code -jar}. The launch jar's manifest already
     * enables native access; Netty's use of {@code sun.misc.Unsafe} would warn on Java 25 without the flag here.
     */
    static List<String> server() {
        return Collections.singletonList("--sun-misc-unsafe-memory-access=allow");
    }

    /**
     * The JVM arguments of a Prism Launcher instance, without the heap, which Prism sets from its
     * own memory settings. Prism doesn't apply Mojang's defaults itself, so the instance carries them.
     */
    static List<String> prism() {
        return new ArrayList<String>(VANILLA_CLIENT);
    }
}
