package sh.pustka.tongs.download;

import java.net.URI;
import java.nio.file.Path;

/**
 * One file to fetch.
 *
 * @param sha1 expected SHA-1 in hex, or null if Mojang doesn't publish one
 * @param size expected size in bytes, or -1 if unknown
 */
public record Download(URI uri, Path target, String sha1, long size) {
}
