package sh.pustka.quench.impl.join;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sh.pustka.quench.impl.Mods;

/**
 * The SHA-512s of the client's own mod jars, which a join compares with the server's. They're
 * worked out on a thread of their own as the game boots, so a join doesn't wait for them. This
 * class holds no client types, so loading it at boot never loads the client's screens.
 */
final class ModHashes {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");
    private static final Map<Path, String> HASHES = new ConcurrentHashMap<>();

    private ModHashes() {
    }

    /** Hashes the loaded jars for both sides, if there are any. */
    static void start() {
        List<Path> jars = Mods.all().stream().filter(mod -> mod.environment().equals("*") && mod.paths().size() == 1)
                .map(mod -> mod.paths().getFirst()).toList();
        if (!jars.isEmpty()) {
            Thread.ofPlatform().daemon().name("Quench mod hashes").start(() -> jars.forEach(ModHashes::of));
        }
    }

    /** The jar's SHA-512, or an empty string if it can't be read. */
    static String of(Path jar) {
        return HASHES.computeIfAbsent(jar.toAbsolutePath(), path -> {
            try {
                return Files.isRegularFile(path) ? Hashes.sha512(path) : "";
            } catch (IOException e) {
                LOGGER.warn("Couldn't read {} to compare it with a server's", path, e);
                return "";
            }
        });
    }
}
