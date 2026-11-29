package sh.pustka.quench.installer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * The JVM flags the installer sets. Each one was measured with the benchmark before it went in,
 * against what the game gets anyway; the README's "JVM flags" section has the numbers.
 *
 * <p>The official launcher gives every 26.3 installation Mojang's defaults from the version JSON's
 * {@code default-user-jvm} arguments: {@code -Xms2G -Xmx4G}, compact object headers, AlwaysPreTouch,
 * string deduplication and ZGC. Quench's installation replaces them with its own list, which keeps
 * all of those but two: G1 instead of ZGC, with Mojang's own G1 settings, and a 512 MB starting heap.
 * Measured on Quench, G1 gave as fast a start, faster ticks and frames, and 16-20% less live heap
 * (it compresses pointers, ZGC doesn't), and the smaller starting heap a slightly faster start with
 * about 1 GB less memory held at the title screen.
 */
final class JvmFlags {
    /** The heap the client starts with; it grows as the game needs, up to {@link #CLIENT_MAX_HEAP_MB}. */
    static final int CLIENT_MIN_HEAP_MB = 512;
    /** Mojang's maximum. A cap that follows the machine's memory waits for measurements on a 4 GB machine. */
    static final int CLIENT_MAX_HEAP_MB = 4096;

    /** The client's flags besides the heap: Mojang's defaults, with Mojang's own G1 settings in place of ZGC. */
    static final List<String> CLIENT = Collections.unmodifiableList(Arrays.asList(
            "-XX:+UseCompactObjectHeaders", "-XX:+AlwaysPreTouch", "-XX:+UseStringDeduplication",
            "-XX:+UseG1GC", "-XX:+UnlockExperimentalVMOptions", "-XX:G1NewSizePercent=20", "-XX:G1ReservePercent=20",
            "-XX:MaxGCPauseMillis=50", "-XX:G1HeapRegionSize=32M"));

    /**
     * The server's flags besides what its scripts need: compact object headers, which took 9% off
     * the live heap at startup, and string deduplication, which Mojang's client defaults use too.
     * The collector stays Java's default, G1; ZGC took 30% more heap.
     */
    static final List<String> SERVER = Collections.unmodifiableList(Arrays.asList(
            "-XX:+UseCompactObjectHeaders", "-XX:+UseStringDeduplication"));

    private JvmFlags() {
    }

    /**
     * Class data sharing, which the installer adds only when asked ({@code --cds}). Java writes an
     * archive of the classes it loaded from the class path as the game exits, and maps it in on the
     * next start: 6.5-8.4% faster to the title screen and 12.7% faster to a server's "Done" when
     * measured, for an archive of 80-130 MB. It's not the default because Java then refuses to start
     * at all alongside a Java agent, which some players add. The path is relative to the game's
     * folder, so no folder name with spaces ends up in the arguments.
     *
     * @param archive the archive's file name, in the game folder's {@code .quench}, which Quench makes as it starts
     */
    static List<String> cds(String archive) {
        return Arrays.asList("-XX:+AutoCreateSharedArchive", "-XX:SharedArchiveFile=.quench/" + archive);
    }

    /**
     * The JVM arguments of the official launcher's Quench installation, which replace Mojang's defaults.
     *
     * @param cdsArchive the class data archive's name, or null for none
     */
    static String launcherJavaArgs(String cdsArchive) {
        List<String> flags = new ArrayList<String>();
        flags.add("-Xms" + CLIENT_MIN_HEAP_MB + "M");
        flags.add("-Xmx" + (CLIENT_MAX_HEAP_MB / 1024) + "G");
        flags.addAll(CLIENT);
        if (cdsArchive != null) {
            flags.addAll(cds(cdsArchive));
        }
        return String.join(" ", flags);
    }

    /**
     * What the server's start scripts pass besides {@code -jar}. The launch jar's manifest already
     * enables native access; Netty's use of {@code sun.misc.Unsafe} would warn on Java 25 without the last flag.
     */
    static List<String> server(boolean cds) {
        List<String> flags = new ArrayList<String>(SERVER);
        if (cds) {
            flags.addAll(cds("quench-server.jsa"));
        }
        flags.add("--sun-misc-unsafe-memory-access=allow");
        return flags;
    }

    /**
     * The JVM arguments of a Prism Launcher instance, without the heap, which Prism sets from its
     * own memory settings: {@link #CLIENT_MIN_HEAP_MB} and {@link #CLIENT_MAX_HEAP_MB}.
     *
     * @param cdsArchive the class data archive's name, or null for none
     */
    static List<String> prism(String cdsArchive) {
        List<String> flags = new ArrayList<String>(CLIENT);
        if (cdsArchive != null) {
            flags.addAll(cds(cdsArchive));
        }
        return flags;
    }
}
