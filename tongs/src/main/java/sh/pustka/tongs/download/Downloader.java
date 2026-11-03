package sh.pustka.tongs.download;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import org.gradle.api.logging.Logger;

/**
 * Fetches files over HTTP into the Tongs cache. Every file is written to a temporary
 * sibling first and moved into place only after its size and hash check out, so an
 * interrupted build never leaves a truncated jar behind.
 */
public final class Downloader {
    private static final int ATTEMPTS = 3;

    private final HttpClient client;
    private final Logger logger;

    public Downloader(Logger logger) {
        this.logger = logger;
        HttpClient.Builder builder = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(30));
        ProxySelector proxy = ProxySelector.getDefault();
        if (proxy != null) {
            builder.proxy(proxy);
        }
        this.client = builder.build();
    }

    /** True if the target exists and matches the expected size, or the hash when the size is unknown. */
    public static boolean isPresent(Download download) throws IOException {
        Path target = download.target();
        if (!Files.isRegularFile(target)) {
            return false;
        }
        if (download.size() >= 0) {
            return Files.size(target) == download.size();
        }
        return download.sha1() == null || download.sha1().equalsIgnoreCase(sha1(target));
    }

    /** Downloads the file unless it is already present. */
    public void download(Download download) throws IOException {
        if (!isPresent(download)) {
            fetch(download);
        }
    }

    /** Downloads every file that isn't present yet, several at a time. */
    public void downloadAll(String what, Collection<Download> downloads, int parallelism) throws IOException {
        List<Download> missing = new ArrayList<>();
        for (Download download : downloads) {
            if (!isPresent(download)) {
                missing.add(download);
            }
        }
        if (missing.isEmpty()) {
            return;
        }

        int total = missing.size();
        int reportEvery = Math.max(1, total / 10);
        logger.lifecycle("Tongs: downloading {} {}", total, what);

        ExecutorService pool = Executors.newFixedThreadPool(Math.min(parallelism, total), runnable -> {
            Thread thread = new Thread(runnable, "tongs-download");
            thread.setDaemon(true);
            return thread;
        });
        try {
            AtomicInteger done = new AtomicInteger();
            List<Future<?>> futures = new ArrayList<>();
            for (Download download : missing) {
                futures.add(pool.submit(() -> {
                    fetch(download);
                    int finished = done.incrementAndGet();
                    if (finished % reportEvery == 0 && finished < total) {
                        logger.lifecycle("Tongs: {}/{} {}", finished, total, what);
                    }
                    return null;
                }));
            }

            IOException failure = null;
            for (Future<?> future : futures) {
                try {
                    future.get();
                } catch (ExecutionException e) {
                    if (failure == null) {
                        failure = new IOException("Failed to download " + what, e.getCause());
                    } else {
                        failure.addSuppressed(e.getCause());
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new InterruptedIOException("Interrupted while downloading " + what);
                }
            }
            if (failure != null) {
                throw failure;
            }
        } finally {
            pool.shutdownNow();
        }
    }

    /** Downloads the file even if a copy already exists, replacing it. */
    public void fetch(Download download) throws IOException {
        IOException last = null;
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            try {
                fetchOnce(download);
                return;
            } catch (InterruptedIOException e) {
                throw e;
            } catch (IOException e) {
                last = e;
                if (attempt < ATTEMPTS) {
                    logger.info("Tongs: retrying {} after: {}", download.uri(), e.getMessage());
                    sleep(attempt * 1000L);
                }
            }
        }
        throw last;
    }

    private void fetchOnce(Download download) throws IOException {
        Path target = download.target();
        Files.createDirectories(target.getParent());
        Path temp = Files.createTempFile(target.getParent(), target.getFileName().toString(), ".part");
        try {
            HttpRequest request = HttpRequest.newBuilder(download.uri()).timeout(Duration.ofMinutes(5)).build();
            HttpResponse<Path> response;
            try {
                response = client.send(request, HttpResponse.BodyHandlers.ofFile(temp));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("Interrupted while downloading " + download.uri());
            }
            if (response.statusCode() != 200) {
                throw new IOException("HTTP " + response.statusCode() + " from " + download.uri());
            }
            if (download.size() >= 0 && Files.size(temp) != download.size()) {
                throw new IOException("Expected " + download.size() + " bytes from " + download.uri()
                        + " but got " + Files.size(temp));
            }
            if (download.sha1() != null) {
                String actual = sha1(temp);
                if (!actual.equalsIgnoreCase(download.sha1())) {
                    throw new IOException("SHA-1 mismatch for " + download.uri()
                            + ": expected " + download.sha1() + ", got " + actual);
                }
            }
            moveIntoPlace(temp, download);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void moveIntoPlace(Path temp, Download download) throws IOException {
        try {
            try {
                Files.move(temp, download.target(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, download.target(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            // Another build may have written the same file first, and Windows refuses to
            // replace a file that a running game has open. Either way a good copy is there.
            if (!isPresent(download)) {
                throw e;
            }
        }
    }

    public static String sha1(Path file) throws IOException {
        return hash(file, "SHA-1");
    }

    /** Hex digest of a file, for an algorithm every JVM ships (SHA-1, SHA-256). */
    public static String hash(Path file, String algorithm) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance(algorithm);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every JVM ships " + algorithm, e);
        }
        byte[] buffer = new byte[64 * 1024];
        try (InputStream in = Files.newInputStream(file)) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static void sleep(long millis) throws InterruptedIOException {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted while waiting to retry a download");
        }
    }
}
