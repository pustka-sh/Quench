package sh.pustka.quench.impl.join;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;

/**
 * Downloads one mod's file, checked twice before it's kept: against the SHA-512 the server
 * gives, and against its source's own. For Modrinth, that's the hash Modrinth publishes for the
 * file, and the file's URL comes from Modrinth too. For another host, which the player must
 * trust, it's the {@code .sha512} next to the jar, as Maven repositories publish.
 */
final class Downloads {
    private Downloads() {
    }

    /** Told of each block of bytes as it arrives; true from {@link #cancelled} stops the download. */
    interface Progress {
        void received(long bytes);

        boolean cancelled();
    }

    /** A download that went wrong, with a message for the player that names the mod. */
    static final class DownloadException extends IOException {
        DownloadException(String message) {
            super(message);
        }

        DownloadException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** The SHA-512 published next to a file, in {@code <url>.sha512}, in lowercase hex. */
    static String publishedSha512(String url) throws IOException {
        String text = Http.get(url + ".sha512").trim();
        String hex = text.isEmpty() ? "" : text.split("\\s+")[0].toLowerCase(Locale.ROOT);
        if (!hex.matches("[0-9a-f]{128}")) {
            throw new IOException(url + ".sha512 doesn't hold a SHA-512");
        }
        return hex;
    }

    /**
     * Downloads the mod's file to {@code target}, replacing what's there, once both hashes match.
     * Nothing is left at {@code target} if they don't.
     */
    static void download(Manifest.Mod mod, TrustedSources trust, Path target, Progress progress) throws IOException {
        String what = mod.name() + " " + mod.version();
        String url;
        String sourceHash;
        String sourceName;
        switch (mod.source()) {
            case Manifest.Modrinth modrinth -> {
                Modrinth.VersionFile file;
                try {
                    file = Modrinth.file(modrinth, mod.sha512());
                } catch (IOException e) {
                    throw new DownloadException("Couldn't find " + what + " on Modrinth: " + e.getMessage(), e);
                }
                if (file.size() >= 0 && file.size() != mod.size()) {
                    throw new DownloadException("Modrinth's " + what + " is " + file.size() + " bytes, but the server's is " + mod.size());
                }
                url = file.url();
                sourceHash = file.sha512();
                sourceName = "Modrinth";
            }
            case Manifest.Url source -> {
                if (!trust.trusts(source.host())) {
                    throw new DownloadException(what + " comes from " + source.host() + ", which you haven't trusted");
                }
                try {
                    sourceHash = publishedSha512(source.url());
                } catch (IOException e) {
                    throw new DownloadException("Couldn't get the SHA-512 " + source.host() + " publishes for " + what
                            + ", which Quench checks the file against: " + e.getMessage(), e);
                }
                if (!sourceHash.equals(mod.sha512())) {
                    throw new DownloadException(source.host() + "'s SHA-512 for " + what + " doesn't match the server's, so it isn't downloaded");
                }
                url = source.url();
                sourceName = source.host();
            }
            case null -> throw new DownloadException("The server names nowhere to download " + what + " from");
        }

        Files.createDirectories(target.getParent());
        Path part = target.resolveSibling(target.getFileName() + ".part");
        MessageDigest digest = Hashes.digest("SHA-512");
        long total = 0;
        try (InputStream in = Http.stream(url); OutputStream out = Files.newOutputStream(part)) {
            byte[] buffer = new byte[64 * 1024];
            for (int read; (read = in.read(buffer)) > 0; ) {
                if (progress.cancelled()) {
                    throw new InterruptedIOException("Download cancelled");
                }
                total += read;
                if (total > mod.size()) {
                    throw new DownloadException(sourceName + " sent more of " + what + " than the server's " + mod.size() + " bytes");
                }
                digest.update(buffer, 0, read);
                out.write(buffer, 0, read);
                progress.received(read);
            }
        } catch (DownloadException | InterruptedIOException e) {
            Files.deleteIfExists(part);
            throw e;
        } catch (IOException e) {
            Files.deleteIfExists(part);
            throw new DownloadException("Couldn't download " + what + " from " + sourceName + ": " + e.getMessage(), e);
        }
        String hash = HexFormat.of().formatHex(digest.digest());
        if (total != mod.size() || !hash.equals(mod.sha512())) {
            Files.deleteIfExists(part);
            throw new DownloadException("The " + what + " that " + sourceName + " sent doesn't match the server's SHA-512, so it isn't kept");
        }
        if (!hash.equals(sourceHash)) {
            Files.deleteIfExists(part);
            throw new DownloadException("The " + what + " that " + sourceName + " sent doesn't match " + sourceName + "'s own SHA-512, so it isn't kept");
        }
        Files.move(part, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
