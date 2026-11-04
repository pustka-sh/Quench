package sh.pustka.quench.launch.mod;

import java.nio.file.Path;
import java.util.List;

/**
 * A mod found on disk.
 *
 * @param paths the mod's jar, or in development its classes and resources folders
 */
public record ModCandidate(ModMetadata metadata, List<Path> paths) {
}
