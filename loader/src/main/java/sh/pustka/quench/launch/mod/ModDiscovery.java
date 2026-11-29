package sh.pustka.quench.launch.mod;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Finds mods: every jar in the game directory's {@code mods} folder, plus in development the mod
 * being built, whose classes and resources folders Tongs passes in {@code quench.devMod}.
 *
 * <p>Only each jar's {@code quench.mod.json} is read, never the whole jar, and only for jars the
 * {@link ModIndex mod index} doesn't already know: new ones, and ones whose size or modification
 * time changed. Those are read in parallel when there are six or more.
 * {@code -Dquench.modIndex=false} reads every jar, every launch.
 */
public final class ModDiscovery {
    /** Tongs sets this to the dev mod's folders, separated by the path separator. */
    public static final String DEV_MOD_PROPERTY = "quench.devMod";
    /**
     * How many jars to read before it's worth doing it in parallel. Measured on 1.5 MB jars:
     * two read in parallel took 5.5 ms against 4.9 ms one after another, eight about the same,
     * and sixteen 7.7 ms against 9.7 ms.
     */
    private static final int PARALLEL_READS = 6;
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");

    private ModDiscovery() {
    }

    /**
     * @param root the game directory, or the folder of the server profile the game runs with:
     *             its {@code mods} folder is read, and its {@code .quench/cache} keeps the index
     */
    public static List<ModCandidate> discover(Path root, String devMod) throws ModLoadingException {
        Path index = "false".equalsIgnoreCase(System.getProperty("quench.modIndex"))
                ? null
                : root.resolve(".quench").resolve("cache").resolve("mod-index.json");
        return discover(root, devMod, index);
    }

    /** @param indexFile where the mod index is kept, or null to read every jar */
    static List<ModCandidate> discover(Path gameDirectory, String devMod, Path indexFile) throws ModLoadingException {
        List<ModCandidate> found = new ArrayList<>();
        List<String> problems = new ArrayList<>();

        if (devMod != null && !devMod.isBlank()) {
            List<Path> paths = Arrays.stream(devMod.split(File.pathSeparator)).filter(p -> !p.isBlank()).map(Path::of).filter(Files::exists).toList();
            Path metadata = paths.stream().map(p -> p.resolve(ModMetadata.FILE)).filter(Files::isRegularFile).findFirst().orElse(null);
            if (metadata != null) {
                String source = "the mod being developed (" + metadata.getParent() + ")";
                try {
                    add(found, problems, paths, Files.readString(metadata), source);
                } catch (IOException e) {
                    problems.add(source + " can't be read: " + e.getMessage());
                }
            }
        }

        Path mods = gameDirectory.resolve("mods");
        if (Files.isDirectory(mods)) {
            fromModsFolder(mods, indexFile, found, problems);
        }

        if (!problems.isEmpty()) {
            throw new ModLoadingException(problems);
        }
        return found;
    }

    /** A jar in the mods folder, with what its fingerprint is made of. */
    private record Jar(Path path, String name, long size, long modified) {
    }

    /** What reading a jar gave: its metadata, null if it has none, or why it couldn't be read. */
    private record Read(String metadata, IOException error) {
    }

    private static void fromModsFolder(Path mods, Path indexFile, List<ModCandidate> found, List<String> problems) {
        long start = System.nanoTime();
        List<Jar> jars;
        try {
            jars = jars(mods, problems);
        } catch (IOException e) {
            problems.add("The mods folder " + mods + " can't be read: " + e.getMessage());
            return;
        }

        ModIndex index = indexFile == null ? ModIndex.empty() : ModIndex.load(indexFile);
        List<Jar> unknown = new ArrayList<>();
        for (Jar jar : jars) {
            if (index.find(jar.name(), jar.size(), jar.modified()) == null) {
                unknown.add(jar);
            }
        }
        // New and changed jars are read in parallel when there are enough of them. Opening a jar
        // reads only its index, then the one file
        Map<String, Read> reads = new ConcurrentHashMap<>();
        if (unknown.size() >= PARALLEL_READS) {
            unknown.parallelStream().forEach(jar -> reads.put(jar.name(), read(jar.path())));
        } else {
            for (Jar jar : unknown) {
                reads.put(jar.name(), read(jar.path()));
            }
        }

        Set<String> names = new HashSet<>();
        for (Jar jar : jars) {
            names.add(jar.name());
            String metadata;
            Read read = reads.get(jar.name());
            if (read == null) {
                metadata = index.find(jar.name(), jar.size(), jar.modified()).metadata();
            } else if (read.error() != null) {
                problems.add(jar.name() + " can't be read: " + read.error().getMessage());
                continue;
            } else {
                metadata = read.metadata();
                index.put(jar.name(), new ModIndex.Entry(jar.size(), jar.modified(), metadata));
            }
            if (metadata == null) {
                // Probably a library or a mod for another loader, which Quench doesn't run
                LOGGER.warn("Skipping {} in the mods folder: it has no {}, so it isn't a Quench mod", jar.name(), ModMetadata.FILE);
                continue;
            }
            add(found, problems, List.of(jar.path()), metadata, jar.name());
        }

        index.keepOnly(names);
        if (indexFile != null) {
            try {
                index.saveIfChanged(indexFile);
            } catch (IOException e) {
                LOGGER.warn("Couldn't save the mod index to {}; the mod jars will be read again next launch", indexFile, e);
            }
        }
        if (!jars.isEmpty()) {
            LOGGER.debug("Mods folder: {} jars in {} ms, {} read and {} from the mod index",
                    jars.size(), (System.nanoTime() - start) / 1_000_000, unknown.size(), jars.size() - unknown.size());
        }
    }

    /**
     * The jars in the mods folder, by name, with their sizes and modification times. The folder
     * is walked rather than each file asked: on Windows, asking opens the file, which took 15 ms
     * for 200 jars, while the walk takes them from the folder listing. Links are followed, so a
     * linked jar's size and time are its target's.
     */
    private static List<Jar> jars(Path mods, List<String> problems) throws IOException {
        List<Jar> jars = new ArrayList<>();
        Files.walkFileTree(mods, EnumSet.of(FileVisitOption.FOLLOW_LINKS), 1, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                if (!isJar(file)) {
                    return FileVisitResult.CONTINUE;
                }
                if (attributes.isRegularFile()) {
                    jars.add(new Jar(file, file.getFileName().toString(), attributes.size(), attributes.lastModifiedTime().toMillis()));
                } else {
                    // A folder, or a link to a jar that's gone
                    LOGGER.warn("Skipping {} in the mods folder: it isn't a file", file.getFileName());
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException e) throws IOException {
                if (file.equals(mods)) {
                    throw e;
                }
                if (isJar(file)) {
                    problems.add(file.getFileName() + " can't be read: " + e.getMessage());
                }
                return FileVisitResult.CONTINUE;
            }
        });
        jars.sort((a, b) -> a.name().compareTo(b.name()));
        return jars;
    }

    private static boolean isJar(Path file) {
        String name = file.getFileName().toString();
        return name.regionMatches(true, name.length() - 4, ".jar", 0, 4);
    }

    private static void add(List<ModCandidate> found, List<String> problems, List<Path> paths, String json, String source) {
        try {
            found.add(new ModCandidate(ModMetadata.parse(json, source), paths));
        } catch (ModLoadingException e) {
            problems.addAll(e.problems());
        }
    }

    private static Read read(Path jar) {
        try {
            return new Read(metadataFromJar(jar), null);
        } catch (IOException e) {
            return new Read(null, e);
        }
    }

    /** The jar's quench.mod.json, or null if it has none. Opening a jar reads only its index, not its contents. */
    private static String metadataFromJar(Path jar) throws IOException {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            ZipEntry entry = zip.getEntry(ModMetadata.FILE);
            if (entry == null) {
                return null;
            }
            try (InputStream in = zip.getInputStream(entry)) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
    }
}
