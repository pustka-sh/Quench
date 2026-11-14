package sh.pustka.tongs.ide;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * A launch spec as Tongs' run tasks write it: the exact command {@code runClient} or
 * {@code runServer} runs. IDE run configurations are made from these, so they start the game the
 * same way.
 *
 * @param java the java executable
 */
public record LaunchSpec(String side, Path java, List<String> jvmArgs, List<String> classpath, String mainClass, List<String> args,
                         Path workingDir) {

    public static LaunchSpec read(Path file) throws IOException {
        JsonObject json = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        return new LaunchSpec(json.get("side").getAsString(), Path.of(json.get("java").getAsString()), strings(json.getAsJsonArray("jvmArgs")),
                strings(json.getAsJsonArray("classpath")), json.get("mainClass").getAsString(), strings(json.getAsJsonArray("args")),
                Path.of(json.get("workingDir").getAsString()));
    }

    /** The Java installation the executable belongs to, as IDEs want it. */
    public Path javaHome() {
        Path bin = java.getParent();
        return bin != null && bin.getParent() != null ? bin.getParent() : java;
    }

    private static List<String> strings(JsonArray array) {
        List<String> strings = new ArrayList<>();
        array.forEach(element -> strings.add(element.getAsString()));
        return List.copyOf(strings);
    }
}
