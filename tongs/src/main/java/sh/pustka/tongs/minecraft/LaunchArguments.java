package sh.pustka.tongs.minecraft;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/** Turns the argument lists of a version JSON into a command line. */
public final class LaunchArguments {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([^}]+)}");

    private LaunchArguments() {
    }

    /** Keeps the arguments whose rules allow them, with placeholders still in place. */
    public static List<String> select(JsonArray arguments, Platform platform, Map<String, Boolean> features) {
        List<String> selected = new ArrayList<>();
        for (JsonElement element : arguments) {
            if (element.isJsonPrimitive()) {
                selected.add(element.getAsString());
                continue;
            }
            JsonObject conditional = element.getAsJsonObject();
            if (!Rules.allows(conditional.getAsJsonArray("rules"), platform, features)) {
                continue;
            }
            JsonElement value = conditional.get("value");
            if (value.isJsonArray()) {
                value.getAsJsonArray().forEach(item -> selected.add(item.getAsString()));
            } else {
                selected.add(value.getAsString());
            }
        }
        return selected;
    }

    /**
     * Fills in JVM argument placeholders. The classpath is dropped because the run task sets
     * it itself, and arguments whose placeholders have no value are left out.
     */
    public static List<String> jvm(List<String> arguments, Map<String, String> values) {
        List<String> result = new ArrayList<>();
        for (int i = 0; i < arguments.size(); i++) {
            String argument = arguments.get(i);
            if ((argument.equals("-cp") || argument.equals("-classpath")) && i + 1 < arguments.size()) {
                i++;
                continue;
            }
            String filled = fill(argument, values);
            if (filled != null) {
                result.add(filled);
            }
        }
        return result;
    }

    /**
     * Fills in game argument placeholders. A value with no known substitution is left out
     * together with the flag before it, so "--xuid ${auth_xuid}" disappears as a pair.
     */
    public static List<String> game(List<String> arguments, Map<String, String> values) {
        List<String> result = new ArrayList<>();
        for (String argument : arguments) {
            String filled = fill(argument, values);
            if (filled != null) {
                result.add(filled);
            } else if (!argument.startsWith("--") && !result.isEmpty() && result.get(result.size() - 1).startsWith("--")) {
                result.remove(result.size() - 1);
            }
        }
        return result;
    }

    /** Returns null if any placeholder has no value. */
    private static String fill(String argument, Map<String, String> values) {
        Matcher matcher = PLACEHOLDER.matcher(argument);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String value = values.get(matcher.group(1));
            if (value == null) {
                return null;
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(value));
        }
        matcher.appendTail(out);
        return out.toString();
    }
}
