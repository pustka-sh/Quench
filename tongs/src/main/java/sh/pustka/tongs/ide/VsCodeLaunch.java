package sh.pustka.tongs.ide;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;

/**
 * Writes VS Code launch configurations into {@code .vscode/launch.json}, and the task each runs
 * first into {@code .vscode/tasks.json}. Each configuration carries the launch spec's whole
 * command, classpath included, since VS Code's Java debugger takes it as given. Entries Tongs
 * didn't write are kept as they are.
 */
public final class VsCodeLaunch {

    private VsCodeLaunch() {
    }

    /**
     * A Java launch configuration for VS Code's Java debugger.
     *
     * @param project    the Java project as VS Code's Java extension imported it, for finding sources
     * @param taskBefore the label of the task to run first
     */
    public static JsonObject configuration(String name, String project, LaunchSpec spec, String taskBefore) {
        JsonObject configuration = new JsonObject();
        configuration.addProperty("type", "java");
        configuration.addProperty("name", name);
        configuration.addProperty("request", "launch");
        configuration.addProperty("mainClass", spec.mainClass());
        configuration.addProperty("projectName", project);
        configuration.addProperty("javaExec", spec.java().toString());
        configuration.addProperty("cwd", spec.workingDir().toString());
        configuration.add("vmArgs", array(spec.jvmArgs()));
        configuration.add("args", array(spec.args()));
        configuration.add("classPaths", array(spec.classpath()));
        // Minecraft's classpath is longer than Windows allows on a command line
        configuration.addProperty("shortenCommandLine", "argfile");
        configuration.addProperty("preLaunchTask", taskBefore);
        configuration.addProperty("console", "integratedTerminal");
        return configuration;
    }

    /** A shell task that runs Gradle tasks with the project's wrapper, from the workspace folder. */
    public static JsonObject gradleTask(String label, List<String> tasks) {
        JsonObject task = new JsonObject();
        task.addProperty("label", label);
        task.addProperty("type", "shell");
        task.addProperty("command", "./gradlew");
        JsonObject windows = new JsonObject();
        windows.addProperty("command", ".\\gradlew.bat");
        task.add("windows", windows);
        task.add("args", array(tasks));
        JsonObject options = new JsonObject();
        options.addProperty("cwd", "${workspaceFolder}");
        task.add("options", options);
        task.add("problemMatcher", new JsonArray());
        return task;
    }

    /**
     * Puts entries into a list in a VS Code JSON file, replacing any with the same name and keeping
     * the rest. VS Code allows comments in these files; they don't survive the rewrite.
     *
     * @param list     {@code configurations} in launch.json, {@code tasks} in tasks.json
     * @param key      what names an entry: {@code name} or {@code label}
     * @param version  the file format version VS Code expects for a new file
     */
    public static void merge(Path file, String list, String key, String version, List<JsonObject> entries) throws IOException {
        JsonObject root;
        if (Files.isRegularFile(file)) {
            try (JsonReader reader = new JsonReader(new StringReader(Files.readString(file)))) {
                reader.setStrictness(Strictness.LENIENT);
                JsonElement parsed = JsonParser.parseReader(reader);
                if (!parsed.isJsonObject()) {
                    throw new IOException(file + " isn't a JSON object");
                }
                root = parsed.getAsJsonObject();
            } catch (JsonParseException e) {
                throw new IOException("Couldn't read " + file + " to add Tongs' entries (" + e.getMessage() + "); fix or delete it", e);
            }
        } else {
            root = new JsonObject();
            root.addProperty("version", version);
        }
        JsonArray existing = root.has(list) && root.get(list).isJsonArray() ? root.getAsJsonArray(list) : new JsonArray();
        Set<String> replaced = new HashSet<>();
        entries.forEach(entry -> replaced.add(entry.get(key).getAsString()));
        JsonArray merged = new JsonArray();
        for (JsonElement element : existing) {
            if (!(element.isJsonObject() && element.getAsJsonObject().has(key) && replaced.contains(element.getAsJsonObject().get(key).getAsString()))) {
                merged.add(element);
            }
        }
        entries.forEach(merged::add);
        root.add(list, merged);
        Files.createDirectories(file.getParent());
        Files.writeString(file, new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root) + System.lineSeparator());
    }

    private static JsonArray array(List<String> values) {
        JsonArray array = new JsonArray();
        values.forEach(array::add);
        return array;
    }
}
