package sh.pustka.quench.impl.join;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** The hashes joining uses: SHA-512 for files, as Modrinth publishes them, and SHA-256 for fingerprints. */
public final class Hashes {
    private Hashes() {
    }

    /** The file's SHA-512, in lowercase hex. */
    public static String sha512(Path file) throws IOException {
        MessageDigest digest = digest("SHA-512");
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            for (int read; (read = in.read(buffer)) > 0; ) {
                digest.update(buffer, 0, read);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    public static String sha512(byte[] bytes) {
        return HexFormat.of().formatHex(digest("SHA-512").digest(bytes));
    }

    /** A short fingerprint of a manifest as sent: the first 16 bytes of its SHA-256, in hex. */
    public static String fingerprint(byte[] bytes) {
        return HexFormat.of().formatHex(digest("SHA-256").digest(bytes), 0, 16);
    }

    static MessageDigest digest(String algorithm) {
        try {
            return MessageDigest.getInstance(algorithm);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Java has no " + algorithm, e);
        }
    }
}
