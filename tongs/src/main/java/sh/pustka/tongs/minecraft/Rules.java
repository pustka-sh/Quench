package sh.pustka.tongs.minecraft;

import java.util.Map;
import java.util.regex.Pattern;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Evaluates the "rules" arrays in version JSONs the way the official launcher does:
 * with no rules everything is allowed, otherwise the last matching rule decides,
 * and nothing is allowed if no rule matches.
 */
public final class Rules {
    private Rules() {
    }

    public static boolean allows(JsonArray rules, Platform platform, Map<String, Boolean> features) {
        if (rules == null || rules.isEmpty()) {
            return true;
        }
        boolean allowed = false;
        for (JsonElement element : rules) {
            JsonObject rule = element.getAsJsonObject();
            if (matches(rule, platform, features)) {
                allowed = "allow".equals(rule.get("action").getAsString());
            }
        }
        return allowed;
    }

    private static boolean matches(JsonObject rule, Platform platform, Map<String, Boolean> features) {
        JsonObject os = rule.getAsJsonObject("os");
        if (os != null) {
            if (os.has("name") && !os.get("name").getAsString().equals(platform.os())) {
                return false;
            }
            if (os.has("arch") && !os.get("arch").getAsString().equals(platform.arch())) {
                return false;
            }
            if (os.has("version") && !Pattern.compile(os.get("version").getAsString()).matcher(platform.version()).find()) {
                return false;
            }
            if (os.has("versionRange") && !inRange(platform.version(), os.getAsJsonObject("versionRange"))) {
                return false;
            }
        }
        JsonObject required = rule.getAsJsonObject("features");
        if (required != null) {
            for (Map.Entry<String, JsonElement> feature : required.entrySet()) {
                if (features.getOrDefault(feature.getKey(), false) != feature.getValue().getAsBoolean()) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Min is inclusive and max exclusive. Mojang pairs ranges as {min: X} and {max: X} to pick
     * between two GC configurations, so treating both ends as inclusive would select both at X.
     */
    private static boolean inRange(String version, JsonObject range) {
        if (range.has("min") && compare(version, range.get("min").getAsString()) < 0) {
            return false;
        }
        return !range.has("max") || compare(version, range.get("max").getAsString()) < 0;
    }

    static int compare(String a, String b) {
        String[] left = a.split("\\.");
        String[] right = b.split("\\.");
        for (int i = 0; i < Math.max(left.length, right.length); i++) {
            int diff = Long.compare(part(left, i), part(right, i));
            if (diff != 0) {
                return diff;
            }
        }
        return 0;
    }

    private static long part(String[] parts, int index) {
        if (index >= parts.length) {
            return 0;
        }
        try {
            return Long.parseLong(parts[index].replaceAll("\\D.*", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
