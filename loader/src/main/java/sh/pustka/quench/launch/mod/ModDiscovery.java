package sh.pustka.quench.launch.mod;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Finds mods: every jar in the game directory's {@code mods} folder, plus in development the mod
 * being built, whose classes and resources folders Tongs passes in {@code quench.devMod}.
 * Only each jar's {@code quench.mod.json} is read, never the whole jar.
 */
public final class ModDiscovery {
    /** Tongs sets this to the dev mod's folders, separated by the path separator. */
    public static final String DEV_MOD_PROPERTY = "quench.devMod";
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");

    private ModDiscovery() {
    }

    public static List<ModCandidate> discover(Path gameDirectory, String devMod) throws ModLoadingException {
        List<ModCandidate> found = new ArrayList<>();
        List<String> problems = new ArrayList<>();

        if (devMod != null && !devMod.isBlank()) {
            List<Path> paths = Arrays.stream(devMod.split(File.pathSeparator)).filter(p -> !p.isBlank()).map(Path::of).filter(Files::exists).toList();
            Path metadata = paths.stream().map(p -> p.resolve(ModMetadata.FILE)).filter(Files::isRegularFile).findFirst().orElse(null);
            if (metadata != null) {
                read(found, problems, paths, () -> Files.readString(metadata), "the mod being developed (" + metadata.getParent() + ")");
            }
        }

        Path mods = gameDirectory.resolve("mods");
        if (Files.isDirectory(mods)) {
            List<Path> jars = new ArrayList<>();
            try (DirectoryStream<Path> files = Files.newDirectoryStream(mods, "*.jar")) {
                files.forEach(jars::add);
            } catch (IOException e) {
                problems.add("The mods folder " + mods + " can't be read: " + e.getMessage());
            }
            jars.sort(null);
            for (Path jar : jars) {
                read(found, problems, List.of(jar), () -> metadataFromJar(jar), jar.getFileName().toString());
            }
        }

        if (!problems.isEmpty()) {
            throw new ModLoadingException(problems);
        }
        return found;
    }

    private interface Reader {
        String read() throws IOException;
    }

    private static void read(List<ModCandidate> found, List<String> problems, List<Path> paths, Reader reader, String source) {
        try {
            String json = reader.read();
            if (json == null) {
                // A jar without metadata: probably a library or a mod for another loader, which Quench doesn't run
                LOGGER.warn("Skipping {} in the mods folder: it has no {}, so it isn't a Quench mod", source, ModMetadata.FILE);
                return;
            }
            found.add(new ModCandidate(ModMetadata.parse(json, source), paths));
        } catch (ModLoadingException e) {
            problems.addAll(e.problems());
        } catch (IOException e) {
            problems.add(source + " can't be read: " + e.getMessage());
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
