package sh.pustka.tongs.worker;

import java.io.IOException;
import java.lang.reflect.AccessFlag;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import sh.pustka.tongs.worker.ClassIndex.ClassInfo;

/**
 * Checks a mod's content files as it builds: Quench's own parser reads each one, as the game will,
 * and Tongs checks what only the build can see: the behavior classes, and whether each block and
 * item has the files that make it show in the game.
 */
final class ContentChecks {
    private static final String BLOCK_BEHAVIOR = "sh/pustka/quench/api/content/BlockBehavior";
    private static final String ITEM_BEHAVIOR = "sh/pustka/quench/api/content/ItemBehavior";

    private ContentChecks() {
    }

    /**
     * @param files         the content files quench.mod.json names
     * @param modId         the mod's id, the namespace of its blocks and items
     * @param resourcesDir  the processed resources, where the files and the mod's assets are
     * @param quenchClasspath Quench and Gson, for Quench's parser
     */
    static void check(List<String> files, String modId, Path resourcesDir, List<Path> quenchClasspath, ClassIndex classes, Report report)
            throws IOException, ReflectiveOperationException {
        for (String file : files) {
            Path path = resourcesDir.resolve(file);
            if (!Files.isRegularFile(path)) {
                report.error("quench.mod.json names the content file " + file + ", which isn't in the mod's resources");
                continue;
            }
            String json = Files.readString(path);
            List<String> problems = QuenchMetadata.contentProblems(quenchClasspath, json, file);
            if (problems == null) {
                report.warn("This version of Quench can't check content files at build time; the game checks " + file + " when it starts");
            } else if (!problems.isEmpty()) {
                report.errors.addAll(problems);
                continue;
            }
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            for (Map.Entry<String, JsonElement> block : entries(root, "blocks")) {
                JsonObject settings = block.getValue().getAsJsonObject();
                behavior(settings, BLOCK_BEHAVIOR, file + ": block " + block.getKey(), classes, report);
                if (!Files.isRegularFile(resourcesDir.resolve("assets/" + modId + "/blockstates/" + block.getKey() + ".json"))) {
                    report.warn(file + ": block " + block.getKey() + " has no assets/" + modId + "/blockstates/" + block.getKey()
                            + ".json, so it shows as a missing model");
                }
                JsonElement item = settings.get("item");
                if (!(item != null && item.isJsonPrimitive() && !item.getAsBoolean())) {
                    itemModel(block.getKey(), modId, file + ": block " + block.getKey() + "'s item", resourcesDir, report);
                }
            }
            for (Map.Entry<String, JsonElement> item : entries(root, "items")) {
                behavior(item.getValue().getAsJsonObject(), ITEM_BEHAVIOR, file + ": item " + item.getKey(), classes, report);
                itemModel(item.getKey(), modId, file + ": item " + item.getKey(), resourcesDir, report);
            }
        }
    }

    private static List<Map.Entry<String, JsonElement>> entries(JsonObject root, String field) {
        JsonElement value = root.get(field);
        return value == null ? List.of() : List.copyOf(value.getAsJsonObject().entrySet());
    }

    private static void itemModel(String name, String modId, String where, Path resourcesDir, Report report) {
        if (!Files.isRegularFile(resourcesDir.resolve("assets/" + modId + "/items/" + name + ".json"))) {
            report.warn(where + " has no assets/" + modId + "/items/" + name + ".json, so it shows as a missing model");
        }
    }

    /** The behavior class must be one Quench can make, of the right interface. */
    private static void behavior(JsonObject settings, String iface, String where, ClassIndex classes, Report report) {
        JsonElement behavior = settings.get("behavior");
        if (behavior == null) {
            return;
        }
        String className = behavior.getAsString();
        ClassInfo info = classes.find(className.replace('.', '/'));
        String type = iface.substring(iface.lastIndexOf('/') + 1);
        if (info == null) {
            report.error(where + ": its behavior " + className + " isn't a class in this mod or on its classpath");
        } else if (!classes.isSubtype(info.name(), iface)) {
            report.error(where + ": its behavior " + className + " doesn't implement " + type);
        } else if (!info.is(AccessFlag.PUBLIC) || info.is(AccessFlag.ABSTRACT) || !Entrypoints.hasPublicNoArgConstructor(info)) {
            report.error(where + ": its behavior " + className + " needs to be a public class with a public constructor that takes no "
                    + "arguments, so Quench can make it");
        }
    }
}
