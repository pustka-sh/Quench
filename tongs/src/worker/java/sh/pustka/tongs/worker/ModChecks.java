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
     *                    {@code minecraftVersion}, the version the mod builds against; and {@code source},
     *                    what quench.mod.json problems say they're about
     * @return {@code errors} and {@code warnings}, lists of messages; {@code added}, the
     *         entrypoints added by kind; and {@code versionLocked}, why the mod is tied to its
     *         Minecraft version, if it is. With errors, no output is written.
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
            return result(report, added, null, null);
        }

        JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) {
                report.error("quench.mod.json must be a JSON object");
                return result(report, added, null, null);
            }
            root = parsed.getAsJsonObject();
        } catch (JsonParseException e) {
            report.error("quench.mod.json isn't valid JSON (" + e.getMessage() + ")");
            return result(report, added, null, null);
        }

        String lockedBecause;
        JsonArray listeners;
        try (ClassIndex classes = new ClassIndex(paths(request, "classesDirs"), paths(request, "classpath"))) {
            String environment = root.has("environment") ? root.get("environment").getAsString() : "*";
            Map<String, List<String>> entrypoints = Entrypoints.index(declaredEntrypoints(root), environment, classes,
                    request.get("generateEntrypoints").getAsBoolean(), report, added);
            List<String> mixins = strings(root.get("mixins"));
            MixinChecks.check(mixins, resourcesDir, classes, report);
            listeners = Listeners.index(listenerClasses(root), environment, classes, report);
            JsonElement content = root.get("content");
            List<String> contentFiles = content == null ? List.of() : content.isJsonPrimitive() ? List.of(content.getAsString()) : strings(content);
            String modId = root.has("id") ? root.get("id").getAsString() : "";
            ContentChecks.check(contentFiles, modId, resourcesDir, paths(request, "quenchClasspath"), classes, report);
            if (!report.errors.isEmpty()) {
                return result(report, added, null, null);
            }
            lockedBecause = versionLockedBecause(classes, mixins);
            String minecraft = request.has("minecraftVersion") ? request.get("minecraftVersion").getAsString() : null;
            boolean lockChanges = lockedBecause != null && minecraft != null
                    ? !root.has("versionLocked") || !root.get("versionLocked").getAsString().equals(minecraft)
                    : root.has("versionLocked");
            // The index replaces whatever the author wrote under "listeners"
            boolean listenersChange = listeners.isEmpty() ? root.has("listeners") : !listeners.equals(root.get("listeners"));
            Files.createDirectories(output.getParent());
            if (added.isEmpty() && !lockChanges && !listenersChange) {
                // Nothing to add, so the file goes in exactly as written
                Files.writeString(output, json);
            } else {
                if (!added.isEmpty()) {
                    JsonObject all = new JsonObject();
                    entrypoints.forEach((kind, classNames) -> all.add(kind, array(classNames)));
                    root.add("entrypoints", all);
                }
                root.remove("listeners");
                if (!listeners.isEmpty()) {
                    root.add("listeners", listeners);
                }
                root.remove("versionLocked");
                if (lockedBecause != null && minecraft != null) {
                    root.addProperty("versionLocked", minecraft);
                }
                Files.writeString(output, GSON.toJson(root) + System.lineSeparator());
            }
        }
        return result(report, added, lockedBecause, listeners);
    }

    /** The listener classes an author listed by name; Tongs' own index entries, from an earlier build, aren't names. */
    private static List<String> listenerClasses(JsonObject root) {
        List<String> classes = new ArrayList<>();
        JsonElement listeners = root.get("listeners");
        if (listeners != null && listeners.isJsonArray()) {
            for (JsonElement element : listeners.getAsJsonArray()) {
                if (element.isJsonPrimitive()) {
                    classes.add(element.getAsString());
                }
            }
        }
        return classes;
    }

    /**
     * Why the mod is tied to the Minecraft version it's built against, or null if it uses only
     * Quench's API: Mixins, or a class that uses one of Minecraft's or Mojang's. Quench then warns
     * when it runs on another version, where such a mod may break.
     */
    private static String versionLockedBecause(ClassIndex classes, List<String> mixins) {
        if (!mixins.isEmpty()) {
            return "it has Mixins";
        }
        for (ClassIndex.ClassInfo info : classes.own()) {
            if (info.minecraftClass() != null) {
                return info.binaryName() + " uses " + info.minecraftClass();
            }
        }
        return null;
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

    private static String result(Report report, Map<String, List<String>> added, String lockedBecause, JsonArray listeners) {
        JsonObject result = new JsonObject();
        result.add("errors", array(report.errors));
        result.add("warnings", array(report.warnings));
        JsonObject addedJson = new JsonObject();
        added.forEach((kind, classNames) -> addedJson.add(kind, array(classNames)));
        result.add("added", addedJson);
        if (lockedBecause != null) {
            result.addProperty("versionLocked", lockedBecause);
        }
        result.addProperty("listeners", listeners == null ? 0 : listeners.size());
        return GSON.toJson(result);
    }
}
