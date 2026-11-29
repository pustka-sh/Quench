package sh.pustka.quench.impl.join;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/** Joining's HTTP: Modrinth's API, checksum files and mod downloads, each with a timeout. */
final class Http {
    /** How long a request may take before giving up, apart from a download's body. */
    static final Duration TIMEOUT = Duration.ofSeconds(15);
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            // Not from HTTPS to plain HTTP
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private Http() {
    }

    /** A request answered with something other than success. */
    static final class StatusException extends IOException {
        final int status;

        StatusException(String url, int status) {
            super(url + " answered HTTP " + status);
            this.status = status;
        }
    }

    static String userAgent() {
        return "Quench/" + System.getProperty("quench.version", "dev");
    }

    static String get(String url) throws IOException {
        return text(request(url).GET().build(), url);
    }

    static String postJson(String url, String json) throws IOException {
        HttpRequest request = request(url).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8)).build();
        return text(request, url);
    }

    /** The response body as a stream, for downloads; the caller closes it. */
    static InputStream stream(String url) throws IOException {
        HttpResponse<InputStream> response = send(request(url).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() / 100 != 2) {
            response.body().close();
            throw new StatusException(url, response.statusCode());
        }
        return response.body();
    }

    private static HttpRequest.Builder request(String url) {
        // A download's body has no overall timeout: a big file on a slow line takes its time
        return HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT).header("User-Agent", userAgent());
    }

    private static String text(HttpRequest request, String url) throws IOException {
        HttpResponse<String> response = send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() / 100 != 2) {
            throw new StatusException(url, response.statusCode());
        }
        return response.body();
    }

    private static <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler) throws IOException {
        try {
            return CLIENT.send(request, handler);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Stopped while waiting for " + request.uri());
        } catch (IllegalArgumentException e) {
            throw new IOException("Can't request " + request.uri() + ": " + e.getMessage(), e);
        }
    }
}
