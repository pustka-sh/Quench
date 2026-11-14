package sh.pustka.tongs.task;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import org.gradle.api.DefaultTask;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.TaskAction;
import org.gradle.api.tasks.UntrackedTask;

/**
 * Swaps the rebuilt mod into the game it's running in, without a restart: tells each game this
 * project started, client or server, to reload what changed. Run it with {@code --continuous} and
 * Gradle rebuilds and reloads on every save.
 */
@UntrackedTask(because = "Talks to the running game")
public abstract class ReloadTask extends DefaultTask {
    /** Where a game with hot reload on says how to reach it, inside its game directory. */
    public static final String STATE_FILE = ".quench/dev/hot-reload.json";

    /** The game directories the project's client and server run in. */
    @Internal
    public abstract ListProperty<File> getGameDirectories();

    @TaskAction
    public void reload() {
        int reached = 0;
        for (File directory : getGameDirectories().get()) {
            Path stateFile = directory.toPath().resolve(STATE_FILE);
            if (!Files.isRegularFile(stateFile)) {
                continue;
            }
            JsonObject state;
            try {
                state = JsonParser.parseString(Files.readString(stateFile)).getAsJsonObject();
            } catch (IOException | JsonParseException | IllegalStateException e) {
                getLogger().warn("Tongs: couldn't read {}: {}", stateFile, e.getMessage());
                continue;
            }
            long pid = state.get("pid").getAsLong();
            if (ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false)) {
                JsonObject report = request(state);
                if (report != null) {
                    reached++;
                    for (Line line : describe(report)) {
                        if (line.warning()) {
                            getLogger().warn(line.text());
                        } else {
                            getLogger().lifecycle(line.text());
                        }
                    }
                }
            }
        }
        if (reached == 0) {
            getLogger().lifecycle("Tongs: no game this project started is running with hot reload. Start one with runClient, runServer "
                    + "or an IDE run configuration, then reload");
        }
    }

    /** Asks the game to reload, and waits for what it did. */
    private JsonObject request(JsonObject state) {
        int port = state.get("port").getAsInt();
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
            // Reloading reads every changed class and resource, and Mixin may make classes anew
            socket.setSoTimeout(120_000);
            Writer out = new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8);
            JsonObject request = new JsonObject();
            request.addProperty("token", state.get("token").getAsString());
            request.addProperty("action", "reload");
            out.write(request + "\n");
            out.flush();
            String response = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8)).readLine();
            if (response == null) {
                getLogger().warn("Tongs: the {} closed the connection without answering", state.get("side").getAsString());
                return null;
            }
            return JsonParser.parseString(response).getAsJsonObject();
        } catch (IOException | JsonParseException | IllegalStateException e) {
            getLogger().warn("Tongs: couldn't reach the {} on port {}: {}", state.get("side").getAsString(), port, e.getMessage());
            return null;
        }
    }

    /** A line of output, and whether it's a warning. */
    record Line(String text, boolean warning) {
    }

    /** What the game reported, as lines for the build's output. */
    static List<Line> describe(JsonObject report) {
        List<Line> lines = new ArrayList<>();
        if (report.has("error")) {
            lines.add(new Line("Tongs: hot reload refused the request: " + report.get("error").getAsString(), true));
            return lines;
        }
        String prefix = "Tongs: hot reload (" + report.get("side").getAsString() + "): ";
        List<String> swapped = strings(report.getAsJsonArray("swapped"));
        JsonObject reapplied = report.getAsJsonObject("reapplied");
        boolean assets = report.has("assets");
        boolean data = report.has("data");
        if (swapped.isEmpty() && reapplied.isEmpty() && !assets && !data && report.getAsJsonArray("problems").isEmpty()
                && report.getAsJsonArray("notes").isEmpty()) {
            lines.add(new Line(prefix + "nothing changed", false));
            return lines;
        }
        if (!swapped.isEmpty()) {
            lines.add(new Line(prefix + "swapped in " + String.join(", ", swapped) + " in " + report.get("millis").getAsLong() + " ms", false));
        }
        for (Map.Entry<String, JsonElement> mixin : reapplied.entrySet()) {
            List<String> targets = strings(mixin.getValue().getAsJsonArray());
            lines.add(new Line(prefix + "applied the Mixin " + mixin.getKey()
                    + (targets.isEmpty() ? " again; nothing it targets is loaded yet" : " again to " + String.join(", ", targets)), false));
        }
        if (assets) {
            lines.add(new Line(prefix + (report.get("assets").getAsBoolean() ? "reloading assets, as F3+T does"
                    : "assets changed, but only the client reloads them"), false));
        }
        if (data) {
            lines.add(new Line(prefix + (report.get("data").getAsBoolean() ? "reloading data, as /reload does"
                    : "data changed, but no world is loaded to reload it into"), false));
        }
        for (String problem : strings(report.getAsJsonArray("problems"))) {
            lines.add(new Line(prefix + problem, true));
        }
        for (String note : strings(report.getAsJsonArray("notes"))) {
            lines.add(new Line(prefix + note, false));
        }
        return lines;
    }

    private static List<String> strings(JsonArray array) {
        List<String> strings = new ArrayList<>();
        if (array != null) {
            array.forEach(element -> strings.add(element.getAsString()));
        }
        return strings;
    }
}
