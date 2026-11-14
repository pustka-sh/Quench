package sh.pustka.tongs.worker;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * Tongs' build-time checks of a mod and its index: checks {@code quench.mod.json} with Quench's own
 * parser, checks the entrypoints and Mixin configs against the mod's classes and Minecraft, and
 * writes the {@code quench.mod.json} that goes in the mod, with every entrypoint listed.
 *
 * <p>Runs in a worker process on the mod's Java. Tongs calls {@link #run} by reflection, so this
 * code is free to use the Class-File API.
 */
public final class ModChecks {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private ModChecks() {
    }

    /**
     * Runs the checks one request describes and returns what they found.
     *
     * @param requestJson {@code modJson}, {@code resourcesDir} and {@code output} paths; {@code classesDirs},
     *                    {@code classpath} and {@code quenchClasspath} lists of paths; {@code generateEntrypoints};
     *                    and {@code source}, what quench.mod.json problems say they're about
     * @return {@code errors} and {@code warnings}, lists of messages, and {@code added}, the
     *         entrypoints added by kind. With errors, no output is written.
     */
    public static String run(String requestJson) throws IOException, ReflectiveOperationException {
        JsonObject request = JsonParser.parseString(requestJson).getAsJsonObject();
        Path modJson = Path.of(request.get("modJson").getAsString());
        Path resourcesDir = Path.of(request.get("resourcesDir").getAsString()).toAbsolutePath().normalize();
        Path output = Path.of(request.get("output").getAsString());
        Report report = new Report();
        Map<String, List<String>> added = new LinkedHashMap<>();

        Files.deleteIfExists(output);
        String json = Files.readString(modJson);
        List<String> problems = QuenchMetadata.problems(paths(request, "quenchClasspath"), json, request.get("source").getAsString());
        if (problems == null) {
            report.warn("This version of Quench can't check quench.mod.json at build time; the game checks it when it starts");
        } else if (!problems.isEmpty()) {
            report.errors.addAll(problems);
            return result(report, added);
        }

        JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) {
                report.error("quench.mod.json must be a JSON object");
                return result(report, added);
            }
            root = parsed.getAsJsonObject();
        } catch (JsonParseException e) {
            report.error("quench.mod.json isn't valid JSON (" + e.getMessage() + ")");
            return result(report, added);
        }

        try (ClassIndex classes = new ClassIndex(paths(request, "classesDirs"), paths(request, "classpath"))) {
            String environment = root.has("environment") ? root.get("environment").getAsString() : "*";
            Map<String, List<String>> entrypoints = Entrypoints.index(declaredEntrypoints(root), environment, classes,
                    request.get("generateEntrypoints").getAsBoolean(), report, added);
            MixinChecks.check(strings(root.get("mixins")), resourcesDir, classes, report);
            if (!report.errors.isEmpty()) {
                return result(report, added);
            }
            Files.createDirectories(output.getParent());
            if (added.isEmpty()) {
                // Nothing to add, so the file goes in exactly as written
                Files.writeString(output, json);
            } else {
                JsonObject all = new JsonObject();
                entrypoints.forEach((kind, classNames) -> all.add(kind, array(classNames)));
                root.add("entrypoints", all);
                Files.writeString(output, GSON.toJson(root) + System.lineSeparator());
            }
        }
        return result(report, added);
    }

    private static Map<String, List<String>> declaredEntrypoints(JsonObject root) {
        Map<String, List<String>> declared = new LinkedHashMap<>();
        JsonElement entrypoints = root.get("entrypoints");
        if (entrypoints != null && entrypoints.isJsonObject()) {
            for (Map.Entry<String, JsonElement> kind : entrypoints.getAsJsonObject().entrySet()) {
                if (Entrypoints.INTERFACES.containsKey(kind.getKey())) {
                    declared.put(kind.getKey(), strings(kind.getValue()));
                }
            }
        }
        return declared;
    }

    private static List<String> strings(JsonElement element) {
        List<String> strings = new ArrayList<>();
        if (element != null && element.isJsonArray()) {
            for (JsonElement value : element.getAsJsonArray()) {
                if (value.isJsonPrimitive()) {
                    strings.add(value.getAsString());
                }
            }
        }
        return strings;
    }

    private static List<Path> paths(JsonObject request, String key) {
        List<Path> paths = new ArrayList<>();
        for (JsonElement element : request.getAsJsonArray(key)) {
            paths.add(Path.of(element.getAsString()));
        }
        return paths;
    }

    private static JsonArray array(List<String> values) {
        JsonArray array = new JsonArray();
        values.forEach(array::add);
        return array;
    }

    private static String result(Report report, Map<String, List<String>> added) {
        JsonObject result = new JsonObject();
        result.add("errors", array(report.errors));
        result.add("warnings", array(report.warnings));
        JsonObject addedJson = new JsonObject();
        added.forEach((kind, classNames) -> addedJson.add(kind, array(classNames)));
        result.add("added", addedJson);
        return GSON.toJson(result);
    }
}
