package sh.pustka.quench.impl.client;

import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import com.mojang.blaze3d.platform.NativeLibrariesBootstrap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sh.pustka.quench.impl.FastStartup;

/**
 * The client's part of {@link FastStartup}: loading native libraries while the main thread
 * bootstraps, and a shorter fade from the loading screen.
 */
public final class ClientStartup {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");
    /** How far into its fade-out the loading screen starts, from {@code -Dquench.loadingScreen}. */
    private static final long FADE_SKIP_MS = fadeSkip(System.getProperty("quench.loadingScreen", "short"));
    private static volatile CompletableFuture<Void> libraries;

    private ClientStartup() {
    }

    /**
     * Replaces {@code NativeLibrariesBootstrap.loadLibraries()} in the client's main: the same
     * loading, on a thread of its own. Unpacking and checking about ten libraries takes a few
     * hundred milliseconds, and the bootstrap that follows on the main thread needs none of them.
     */
    public static void loadLibrariesInBackground() {
        CompletableFuture<Void> loading = new CompletableFuture<>();
        libraries = loading;
        FastStartup.preloadAfter(loading);
        Thread.ofPlatform().daemon().name("Quench native libraries").start(() -> {
            try {
                NativeLibrariesBootstrap.loadLibraries();
                loading.complete(null);
            } catch (Throwable t) {
                loading.completeExceptionally(t);
            }
        });
    }

    /**
     * Waits for the native libraries, right before the first code that needs them. If loading
     * them failed, the failure is thrown here, and vanilla's startup reports it as a crash.
     */
    public static void awaitLibraries() {
        CompletableFuture<Void> loading = libraries;
        if (loading == null) {
            return;
        }
        try {
            loading.join();
        } catch (CompletionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException("Loading native libraries failed", cause);
        }
    }

    /**
     * Replaces the time the loading screen starts fading out from. Vanilla holds the logo for a
     * second after loading finishes, fades it over the next second and removes it at two, so a
     * start set 1.7 s back leaves only the last 0.3 s of the fade.
     *
     * <p>Never below zero: the client's clock counts from when its window system started, so it
     * can read under 1.7 s when loading finishes, and the overlay takes any start below zero for
     * a fade that hasn't begun. It would then never fade, and the game would wait behind it
     * forever. Starting at zero instead only makes that fade a little longer.
     */
    public static long fadeOutStart(long now) {
        return Math.max(0, now - FADE_SKIP_MS);
    }

    private static long fadeSkip(String setting) {
        return switch (setting.toLowerCase(Locale.ROOT)) {
            case "vanilla" -> 0;
            case "instant" -> 2000;
            case "short" -> 1700;
            default -> {
                LOGGER.warn("Unknown -Dquench.loadingScreen={}; using short. It can be short, instant or vanilla", setting);
                yield 1700;
            }
        };
    }
}
