package sh.pustka.quench.impl.join;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * A stand-in for Modrinth and other hosts on the loopback address: each path answers with what
 * the test gave it, and every request is recorded. Paths it wasn't given answer 404.
 */
final class StandIn implements AutoCloseable {
    private final HttpServer server;
    private final Map<String, Function<String, byte[]>> routes = new ConcurrentHashMap<>();
    /** "GET /path" or "POST /path", in order. */
    final List<String> requests = new CopyOnWriteArrayList<>();

    StandIn() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", this::handle);
        server.start();
    }

    /** The URL of a path on the stand-in, such as {@code /v2}. */
    String url(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    void bytes(String path, byte[] bytes) {
        routes.put(path, body -> bytes);
    }

    void text(String path, String text) {
        bytes(path, text.getBytes(StandardCharsets.UTF_8));
    }

    /** Answers a request with what the handler makes of its body. */
    void answer(String path, Function<String, String> handler) {
        routes.put(path, body -> handler.apply(body).getBytes(StandardCharsets.UTF_8));
    }

    private void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        requests.add(exchange.getRequestMethod() + " " + path);
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Function<String, byte[]> route = routes.get(path);
        if (route == null) {
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
            return;
        }
        byte[] answer = route.apply(body);
        exchange.sendResponseHeaders(200, answer.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(answer);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
