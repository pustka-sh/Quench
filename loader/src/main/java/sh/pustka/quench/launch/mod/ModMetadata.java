package sh.pustka.quench.launch.mod;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * A mod's {@code quench.mod.json}, checked against schema 1 from the spec.
 *
 * @param environment  {@code *}, {@code client} or {@code server}: where the mod runs
 * @param entrypoints  class names per kind: {@code main}, {@code client}, {@code server}
 * @param depends      mod id to accepted versions; {@code minecraft}, {@code quench} and {@code java} are built in
 * @param breaks       mod id to versions this mod doesn't work with
 * @param mixins          Mixin config files
 * @param listeners       the listener index Tongs writes as the mod builds: each {@code @Listen} method
 * @param listenerClasses listener classes the author listed by name; only Tongs' index binds listeners
 * @param content         the mod's content files: blocks and items Quench registers for it; see {@link ContentFile}
 * @param versionLocked   the Minecraft version the mod was built against, if it uses Minecraft's own
 *                        classes or Mixins: Tongs writes it as the mod builds. Null for a mod that uses
 *                        only Quench's API, which isn't tied to one Minecraft version
 * @param source          where the file came from, for messages
 */
public record ModMetadata(String id, Version version, String name, String environment, Map<String, List<String>> entrypoints,
                          Map<String, VersionRange> depends, Map<String, VersionRange> breaks, List<String> mixins,
                          List<Listener> listeners, List<String> listenerClasses, List<String> content, String versionLocked, String source) {
    public static final String FILE = "quench.mod.json";
    public static final int SCHEMA = 1;
    /** Listener priorities as the index writes them, earliest first. */
    public static final List<String> PRIORITIES = List.of("earliest", "early", "normal", "late", "latest");
    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9_-]{1,63}");
    private static final Set<String> ENVIRONMENTS = Set.of("*", "client", "server");
    private static final Set<String> ENTRYPOINT_KINDS = Set.of("main", "client", "server");

    /**
     * One {@code @Listen} method, as Tongs indexes it.
     *
     * @param method   its class's binary name and its own name, such as {@code com.example.Listeners.onTick}
     * @param event    its event's binary name, such as {@code sh.pustka.quench.api.event.server.ServerTickEvent$End}
     * @param priority one of {@link #PRIORITIES}
     */
    public record Listener(String method, String event, String priority, boolean receiveCancelled) {
    }
    private static final Set<String> KNOWN_FIELDS = Set.of(
            "schema", "id", "version", "name", "environment", "entrypoints", "listeners", "transformers", "mixins", "depends", "breaks",
            "content", "versionLocked");

    /** True if the mod runs on this side ("client" or "server"). */
    public boolean runsOn(String side) {
        return environment.equals("*") || environment.equals(side);
    }

    /** Parses and checks a {@code quench.mod.json}, reporting every problem it finds, not just the first. */
    public static ModMetadata parse(String json, String source) throws ModLoadingException {
        JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) {
                throw new ModLoadingException(List.of(source + ": " + FILE + " must be a JSON object"));
            }
            root = parsed.getAsJsonObject();
        } catch (JsonParseException e) {
            throw new ModLoadingException(List.of(source + ": " + FILE + " isn't valid JSON (" + e.getMessage() + ")"));
        }

        List<String> problems = new ArrayList<>();
        String where = source + ": " + FILE;
        int schema = -1;
        try {
            if (root.has("schema") && root.get("schema").isJsonPrimitive()) {
                schema = root.get("schema").getAsInt();
            }
        } catch (NumberFormatException e) {
            // Reported below as a wrong schema
        }
        if (schema != SCHEMA) {
            problems.add(where + " has schema " + (schema < 0 ? "missing" : schema) + ", but this Quench reads schema " + SCHEMA);
        }
        String id = string(root, "id", problems, where);
        if (id != null && !ID.matcher(id).matches()) {
            problems.add(where + ": \"id\" must be 2 to 64 lowercase letters, digits, - or _, starting with a letter; got \"" + id + "\"");
        }
        String versionText = string(root, "version", problems, where);
        Version version = versionText == null ? null : Version.parse(versionText);
        if (versionText != null && version == null) {
            problems.add(where + ": \"version\" \"" + versionText + "\" isn't a version like 1.0.0");
        }
        String name = root.has("name") ? string(root, "name", problems, where) : id;
        String environment = root.has("environment") ? string(root, "environment", problems, where) : "*";
        if (environment != null && !ENVIRONMENTS.contains(environment)) {
            problems.add(where + ": \"environment\" must be \"*\", \"client\" or \"server\"; got \"" + environment + "\"");
        }

        Map<String, List<String>> entrypoints = new LinkedHashMap<>();
        JsonObject entrypointObject = object(root, "entrypoints", problems, where);
        if (entrypointObject != null) {
            for (Map.Entry<String, JsonElement> kind : entrypointObject.entrySet()) {
                if (!ENTRYPOINT_KINDS.contains(kind.getKey())) {
                    problems.add(where + ": unknown entrypoint kind \"" + kind.getKey() + "\"; use main, client or server");
                    continue;
                }
                entrypoints.put(kind.getKey(), strings(kind.getValue(), "entrypoints." + kind.getKey(), problems, where));
            }
        }

        Map<String, VersionRange> depends = ranges(root, "depends", problems, where);
        Map<String, VersionRange> breaks = ranges(root, "breaks", problems, where);
        List<String> mixins = root.has("mixins") ? strings(root.get("mixins"), "mixins", problems, where) : List.of();
        String versionLocked = root.has("versionLocked") ? string(root, "versionLocked", problems, where) : null;
        List<Listener> listeners = new ArrayList<>();
        List<String> listenerClasses = new ArrayList<>();
        if (root.has("listeners")) {
            listeners(root.get("listeners"), listeners, listenerClasses, problems, where);
        }
        if (root.has("transformers")) {
            strings(root.get("transformers"), "transformers", problems, where);
        }
        // One file, or a list of them
        List<String> content = new ArrayList<>();
        if (root.has("content") && root.get("content").isJsonPrimitive()) {
            String file = string(root, "content", problems, where);
            if (file != null) {
                content.add(file);
            }
        } else if (root.has("content")) {
            content.addAll(strings(root.get("content"), "content", problems, where));
        }
        for (String field : root.keySet()) {
            if (!KNOWN_FIELDS.contains(field)) {
                problems.add(where + ": unknown field \"" + field + "\"");
            }
        }

        if (!problems.isEmpty()) {
            throw new ModLoadingException(problems);
        }
        return new ModMetadata(id, version, name, environment, Map.copyOf(entrypoints), depends, breaks, mixins, List.copyOf(listeners),
                List.copyOf(listenerClasses), List.copyOf(content), versionLocked, source);
    }

    /** Class names as an author writes them, or index entries as Tongs writes them. */
    private static void listeners(JsonElement value, List<Listener> listeners, List<String> classes, List<String> problems, String where) {
        if (!value.isJsonArray()) {
            problems.add(where + ": \"listeners\" must be a list");
            return;
        }
        for (JsonElement element : value.getAsJsonArray()) {
            if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
                classes.add(element.getAsString());
            } else if (element.isJsonObject()) {
                JsonObject entry = element.getAsJsonObject();
                String method = string(entry, "method", problems, where + ": a listener");
                String event = string(entry, "event", problems, where + ": a listener");
                String priority = entry.has("priority") ? string(entry, "priority", problems, where + ": a listener") : "normal";
                if (priority != null && !PRIORITIES.contains(priority)) {
                    problems.add(where + ": listener " + method + " has the priority \"" + priority + "\"; use one of " + PRIORITIES);
                }
                JsonElement receive = entry.get("receiveCancelled");
                boolean receiveCancelled = receive != null && receive.isJsonPrimitive() && receive.getAsJsonPrimitive().isBoolean()
                        && receive.getAsBoolean();
                if (method != null && event != null && priority != null) {
                    listeners.add(new Listener(method, event, priority, receiveCancelled));
                }
            } else {
                problems.add(where + ": \"listeners\" must hold listener class names or Tongs' listener entries");
            }
        }
    }

    private static String string(JsonObject root, String field, List<String> problems, String where) {
        JsonElement value = root.get(field);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            problems.add(where + ": \"" + field + "\" " + (value == null ? "is missing" : "must be a string"));
            return null;
        }
        return value.getAsString();
    }

    private static JsonObject object(JsonObject root, String field, List<String> problems, String where) {
        JsonElement value = root.get(field);
        if (value == null) {
            return null;
        }
        if (!value.isJsonObject()) {
            problems.add(where + ": \"" + field + "\" must be an object");
            return null;
        }
        return value.getAsJsonObject();
    }

    private static List<String> strings(JsonElement value, String field, List<String> problems, String where) {
        if (!value.isJsonArray()) {
            problems.add(where + ": \"" + field + "\" must be a list of strings");
            return List.of();
        }
        List<String> strings = new ArrayList<>();
        for (JsonElement element : (JsonArray) value) {
            if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
                strings.add(element.getAsString());
            } else {
                problems.add(where + ": \"" + field + "\" must contain only strings");
            }
        }
        return List.copyOf(strings);
    }

    private static Map<String, VersionRange> ranges(JsonObject root, String field, List<String> problems, String where) {
        JsonObject object = object(root, field, problems, where);
        if (object == null) {
            return Map.of();
        }
        Map<String, VersionRange> ranges = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
            JsonElement value = entry.getValue();
            VersionRange range = value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() ? VersionRange.parse(value.getAsString()) : null;
            if (range == null) {
                problems.add(where + ": \"" + field + "\" has an unreadable version range for \"" + entry.getKey() + "\": " + value);
            } else {
                ranges.put(entry.getKey(), range);
            }
        }
        return ranges;
    }
}
