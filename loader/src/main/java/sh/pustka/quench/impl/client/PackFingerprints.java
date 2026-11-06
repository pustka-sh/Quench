package sh.pustka.quench.impl.client;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.net.URISyntaxException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.stream.Stream;

import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.server.packs.FilePackResources;
import net.minecraft.server.packs.FixedPathPackResources;
import net.minecraft.server.packs.OverlayedPackResources;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.resources.ResourceManager;

/**
 * Fingerprints what a resource manager's packs hold, in order, without reading their contents:
 * <ul>
 *   <li>a zip pack, or a mod's jar, by its path, size and modification time;</li>
 *   <li>a folder pack, or a mod's resources folder, by the path, size and modification time of
 *       every file in it;</li>
 *   <li>vanilla's own packs by the game version and the game jar.</li>
 * </ul>
 * A pack of a kind not listed here makes the whole fingerprint unknown, so nothing is cached for
 * it. The few fields Minecraft keeps private are read reflectively, by their 26.3 names.
 */
final class PackFingerprints {
    /** Fingerprints of packs already looked at, as every atlas in a reload asks about the same packs. */
    private static final Map<PackResources, String> KNOWN = new WeakHashMap<>();
    private static volatile String gameJar;

    private PackFingerprints() {
    }

    /** The fingerprint of every pack, or null if one is of a kind Quench can't fingerprint. */
    static String of(ResourceManager resources) {
        StringBuilder fingerprint = new StringBuilder();
        for (PackResources pack : resources.listPacks().toList()) {
            String one = of(pack);
            if (one == null) {
                return null;
            }
            fingerprint.append(pack.packId()).append('=').append(one).append('\n');
        }
        return fingerprint.toString();
    }

    private static String of(PackResources pack) {
        synchronized (KNOWN) {
            String known = KNOWN.get(pack);
            if (known != null) {
                return known;
            }
        }
        String fingerprint;
        try {
            fingerprint = compute(pack);
        } catch (IOException | ReflectiveOperationException | RuntimeException e) {
            return null;
        }
        if (fingerprint != null) {
            synchronized (KNOWN) {
                KNOWN.put(pack, fingerprint);
            }
        }
        return fingerprint;
    }

    private static String compute(PackResources pack) throws IOException, ReflectiveOperationException {
        if (pack instanceof FilePackResources) {
            Object access = field(FilePackResources.class, "zipFileAccess").get(pack);
            File file = (File) field(access.getClass(), "file").get(access);
            return "zip " + file(file.toPath()) + " " + field(FilePackResources.class, "prefix").get(pack);
        }
        if (pack instanceof PathPackResources) {
            return folder((Path) field(PathPackResources.class, "root").get(pack));
        }
        if (pack instanceof OverlayedPackResources) {
            StringBuilder layers = new StringBuilder("layers [");
            for (Object layer : (List<?>) field(OverlayedPackResources.class, "packResourcesStack").get(pack)) {
                String one = of((PackResources) layer);
                if (one == null) {
                    return null;
                }
                layers.append(one).append("; ");
            }
            return layers.append(']').toString();
        }
        if (pack instanceof FixedPathPackResources) {
            // Vanilla's own pack and its built-in ones, from the game jar and its version's assets
            String jar = gameJar();
            return jar == null ? null : "game " + SharedConstants.getCurrentVersion().id() + " " + jar;
        }
        return null;
    }

    /** A folder's files by path, size and modification time; inside a jar, the jar's. */
    private static String folder(Path root) throws IOException {
        if (root.getFileSystem() != FileSystems.getDefault()) {
            String jar = gameJar();
            return jar == null ? null : "in-jar " + root.toUri() + " " + jar;
        }
        StringBuilder files = new StringBuilder("folder ").append(root.toAbsolutePath()).append(" [");
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.sorted().toList()) {
                BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class);
                if (attributes.isRegularFile()) {
                    files.append(root.relativize(path)).append(' ').append(attributes.size()).append(' ')
                            .append(attributes.lastModifiedTime().toMillis()).append("; ");
                }
            }
        }
        return files.append(']').toString();
    }

    private static String file(Path file) throws IOException {
        BasicFileAttributes attributes = Files.readAttributes(file, BasicFileAttributes.class);
        return file.toAbsolutePath() + " " + attributes.size() + " " + attributes.lastModifiedTime().toMillis();
    }

    /** The jar Minecraft's classes came from, by path, size and modification time. */
    private static String gameJar() throws IOException {
        String known = gameJar;
        if (known == null) {
            try {
                Path jar = Path.of(Minecraft.class.getProtectionDomain().getCodeSource().getLocation().toURI());
                known = Files.isRegularFile(jar) ? file(jar) : jar.toAbsolutePath().toString();
            } catch (URISyntaxException | RuntimeException e) {
                return null;
            }
            gameJar = known;
        }
        return known;
    }

    private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
