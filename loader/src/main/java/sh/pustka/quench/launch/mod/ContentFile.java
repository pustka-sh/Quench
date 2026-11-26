package sh.pustka.quench.launch.mod;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

/**
 * A mod's content file, which {@code quench.mod.json} names under {@code "content"}: the blocks and
 * items Quench registers for it, as data. Quench registers every mod's content in mod load order,
 * just before Minecraft's registries freeze, so mods never race each other for it.
 *
 * <p>This class only reads and checks the file, with no Minecraft classes, so Tongs runs the same
 * checks as a mod builds. Names of Minecraft's own things, such as a sound or a block to copy, are
 * checked when the game registers the content.
 *
 * @param blocks in the order the file lists them
 * @param items  in the order the file lists them, after the blocks' own items
 */
public record ContentFile(List<Block> blocks, List<Item> items) {
    private static final Pattern NAME = Pattern.compile("[a-z0-9_./-]+");
    private static final Pattern ID = Pattern.compile("([a-z0-9_.-]+:)?[a-z0-9_./-]+");
    private static final Set<String> BLOCK_FIELDS = Set.of(
            "copy", "strength", "sound", "color", "light", "requiresTool", "randomTicks", "properties", "default", "behavior", "item");
    private static final Set<String> ITEM_FIELDS = Set.of(
            "stack", "durability", "tool", "fireResistant", "rarity", "behavior", "tab", "after");
    private static final List<String> TOOLS = List.of("axe", "pickaxe", "shovel", "hoe", "sword");
    private static final Set<String> MATERIAL_FIELDS = Set.of("durability", "speed", "attackDamageBonus", "enchantability", "incorrectFor", "repairWith");
    private static final List<String> RARITIES = List.of("common", "uncommon", "rare", "epic");

    /**
     * A block.
     *
     * @param copy         a block whose settings this one starts from, such as {@code minecraft:stone}
     * @param hardness     how long it takes to break, or null to keep the copied or default one
     * @param resistance   how well it stands up to explosions
     * @param sound        a sound type's name, such as {@code stone} or {@code metal}
     * @param color        a map color's name, such as {@code color_red}
     * @param light        light it gives off, the same in every state, or null
     * @param lightByState light by state, such as {@code {"lit=true": 15}}; states that match none give 0
     * @param properties   the properties its states vary by, in order
     * @param defaults     each property's value in the state it's placed in, as written
     * @param behavior     a class implementing {@code BlockBehavior}, or null
     * @param item         its item, or null for a block with none
     */
    public record Block(String name, String copy, Float hardness, Float resistance, String sound, String color, Integer light,
                        Map<String, Integer> lightByState, boolean requiresTool, boolean randomTicks, List<Property> properties,
                        Map<String, String> defaults, String behavior, Item item) {
    }

    /** A block property: {@code boolean}, or {@code int} from {@code min} to {@code max}. */
    public record Property(String name, boolean bool, int min, int max) {
    }

    /**
     * An item, or a block's item, whose name is then the block's.
     *
     * @param stack      how many fit in a stack, or null for 64
     * @param durability how many uses it has, or null
     * @param tool       what kind of tool it is, or null
     * @param rarity     {@code common}, {@code uncommon}, {@code rare} or {@code epic}, or null
     * @param behavior   a class implementing {@code ItemBehavior}, or null
     * @param tab        the creative tab it's shown in, such as {@code minecraft:ingredients}, or null for none
     * @param after      the item it comes after in that tab, or null for the end
     */
    public record Item(String name, Integer stack, Integer durability, Tool tool, boolean fireResistant, String rarity, String behavior,
                       String tab, String after) {
    }

    /**
     * A tool: what kind, how good, and how hard and fast it hits.
     *
     * @param material a vanilla material's name, such as {@code diamond}, or null for {@code custom}
     * @param custom   a material of the mod's own, or null
     * @param damage   attack damage added to the material's
     * @param speed    attack speed, as vanilla's tools give it: -3.0 for an axe
     */
    public record Tool(String kind, String material, Material custom, float damage, float speed) {
    }

    /**
     * A tool material of a mod's own.
     *
     * @param incorrectFor a block tag of blocks it can't mine for drops, such as {@code minecraft:incorrect_for_iron_tool}
     * @param repairWith   an item tag of what repairs it in an anvil, or null
     */
    public record Material(int durability, float speed, float attackDamageBonus, int enchantability, String incorrectFor, String repairWith) {
    }

    /** Reads and checks a content file, reporting every problem at once. */
    public static ContentFile parse(String json, String source) throws ModLoadingException {
        JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) {
                throw new ModLoadingException(List.of(source + " must be a JSON object"));
            }
            root = parsed.getAsJsonObject();
        } catch (JsonParseException e) {
            throw new ModLoadingException(List.of(source + " isn't valid JSON (" + e.getMessage() + ")"));
        }
        List<String> problems = new ArrayList<>();
        for (String field : root.keySet()) {
            if (!field.equals("blocks") && !field.equals("items")) {
                problems.add(source + ": unknown field \"" + field + "\"; use \"blocks\" and \"items\"");
            }
        }
        List<Block> blocks = new ArrayList<>();
        for (Map.Entry<String, JsonElement> entry : entries(root, "blocks", source, problems)) {
            String where = source + ": block " + entry.getKey();
            if (checkName(entry.getKey(), where, problems) && object(entry.getValue(), where, problems) instanceof JsonObject block) {
                blocks.add(block(entry.getKey(), block, where, problems));
            }
        }
        List<Item> items = new ArrayList<>();
        for (Map.Entry<String, JsonElement> entry : entries(root, "items", source, problems)) {
            String where = source + ": item " + entry.getKey();
            if (checkName(entry.getKey(), where, problems) && object(entry.getValue(), where, problems) instanceof JsonObject item) {
                items.add(item(entry.getKey(), item, where, problems));
            }
        }
        if (!problems.isEmpty()) {
            throw new ModLoadingException(problems);
        }
        return new ContentFile(List.copyOf(blocks), List.copyOf(items));
    }

    private static Block block(String name, JsonObject block, String where, List<String> problems) {
        unknownFields(block, BLOCK_FIELDS, where, problems);
        String copy = id(block, "copy", where, problems);
        Float hardness = null;
        Float resistance = null;
        JsonElement strength = block.get("strength");
        if (strength != null) {
            if (number(strength)) {
                hardness = strength.getAsFloat();
                resistance = hardness;
            } else if (strength.isJsonArray() && strength.getAsJsonArray().size() == 2 && number(strength.getAsJsonArray().get(0))
                    && number(strength.getAsJsonArray().get(1))) {
                hardness = strength.getAsJsonArray().get(0).getAsFloat();
                resistance = strength.getAsJsonArray().get(1).getAsFloat();
            } else {
                problems.add(where + ": \"strength\" must be a number, or [hardness, blast resistance]");
            }
        }
        Integer light = null;
        Map<String, Integer> lightByState = Map.of();
        JsonElement lightValue = block.get("light");
        if (lightValue != null) {
            if (number(lightValue) && lightValue.getAsInt() >= 0 && lightValue.getAsInt() <= 15) {
                light = lightValue.getAsInt();
            } else if (lightValue.isJsonObject()) {
                Map<String, Integer> byState = new LinkedHashMap<>();
                for (Map.Entry<String, JsonElement> state : lightValue.getAsJsonObject().entrySet()) {
                    if (!state.getKey().matches("[a-z0-9_]+=[a-z0-9_]+") || !number(state.getValue())
                            || state.getValue().getAsInt() < 0 || state.getValue().getAsInt() > 15) {
                        problems.add(where + ": \"light\" by state maps \"property=value\" to a light level 0 to 15; got \""
                                + state.getKey() + "\": " + state.getValue());
                    } else {
                        byState.put(state.getKey(), state.getValue().getAsInt());
                    }
                }
                lightByState = byState;
            } else {
                problems.add(where + ": \"light\" must be a light level 0 to 15, or levels by state, such as {\"lit=true\": 15}");
            }
        }
        List<Property> properties = new ArrayList<>();
        JsonElement propertiesValue = block.get("properties");
        if (propertiesValue != null) {
            if (!propertiesValue.isJsonObject()) {
                problems.add(where + ": \"properties\" must be an object, such as {\"lit\": \"boolean\", \"level\": [0, 15]}");
            } else {
                for (Map.Entry<String, JsonElement> property : propertiesValue.getAsJsonObject().entrySet()) {
                    Property parsed = property(property.getKey(), property.getValue(), where, problems);
                    if (parsed != null) {
                        properties.add(parsed);
                    }
                }
            }
        }
        Map<String, String> defaults = new LinkedHashMap<>();
        JsonElement defaultValue = block.get("default");
        if (defaultValue != null) {
            if (!defaultValue.isJsonObject()) {
                problems.add(where + ": \"default\" must be an object of property values, such as {\"lit\": false}");
            } else {
                for (Map.Entry<String, JsonElement> value : defaultValue.getAsJsonObject().entrySet()) {
                    Property property = properties.stream().filter(p -> p.name().equals(value.getKey())).findFirst().orElse(null);
                    if (property == null) {
                        problems.add(where + ": \"default\" sets \"" + value.getKey() + "\", which isn't one of its \"properties\"");
                    } else if (property.bool() ? !(value.getValue().isJsonPrimitive() && value.getValue().getAsJsonPrimitive().isBoolean())
                            : !number(value.getValue()) || value.getValue().getAsInt() < property.min() || value.getValue().getAsInt() > property.max()) {
                        problems.add(where + ": \"default\" gives \"" + value.getKey() + "\" the value " + value.getValue() + ", which it can't take");
                    } else {
                        defaults.put(value.getKey(), value.getValue().getAsString());
                    }
                }
            }
        }
        Item item = null;
        JsonElement itemValue = block.get("item");
        if (itemValue == null || (itemValue.isJsonPrimitive() && itemValue.getAsJsonPrimitive().isBoolean() && itemValue.getAsBoolean())) {
            item = item(name, new JsonObject(), where + "'s item", problems);
        } else if (itemValue.isJsonObject()) {
            item = item(name, itemValue.getAsJsonObject(), where + "'s item", problems);
        } else if (!(itemValue.isJsonPrimitive() && itemValue.getAsJsonPrimitive().isBoolean())) {
            problems.add(where + ": \"item\" must be an object of the item's settings, or false for a block with no item");
        }
        return new Block(name, copy, hardness, resistance, string(block, "sound", where, problems), string(block, "color", where, problems),
                light, Map.copyOf(lightByState), bool(block, "requiresTool", where, problems), bool(block, "randomTicks", where, problems),
                List.copyOf(properties), Map.copyOf(defaults), className(block, "behavior", where, problems), item);
    }

    private static Property property(String name, JsonElement value, String where, List<String> problems) {
        if (!name.matches("[a-z0-9_]+")) {
            problems.add(where + ": property names take a-z, 0-9 and _; got \"" + name + "\"");
            return null;
        }
        if (value.isJsonPrimitive() && "boolean".equals(value.getAsString())) {
            return new Property(name, true, 0, 1);
        }
        if (value.isJsonArray() && value.getAsJsonArray().size() == 2 && number(value.getAsJsonArray().get(0)) && number(value.getAsJsonArray().get(1))) {
            int min = value.getAsJsonArray().get(0).getAsInt();
            int max = value.getAsJsonArray().get(1).getAsInt();
            if (min >= 0 && max > min) {
                return new Property(name, false, min, max);
            }
        }
        problems.add(where + ": property \"" + name + "\" must be \"boolean\", or [min, max] numbers from 0 with max above min");
        return null;
    }

    private static Item item(String name, JsonObject item, String where, List<String> problems) {
        unknownFields(item, ITEM_FIELDS, where, problems);
        Integer stack = integer(item, "stack", 1, 99, where, problems);
        Integer durability = integer(item, "durability", 1, Integer.MAX_VALUE, where, problems);
        if (stack != null && stack > 1 && (durability != null || item.has("tool"))) {
            problems.add(where + ": an item that wears out can't stack; leave out \"stack\"");
        }
        Tool tool = null;
        JsonElement toolValue = item.get("tool");
        if (toolValue != null) {
            tool = tool(toolValue, where, problems);
        }
        String rarity = string(item, "rarity", where, problems);
        if (rarity != null && !RARITIES.contains(rarity)) {
            problems.add(where + ": \"rarity\" must be one of " + RARITIES + "; got \"" + rarity + "\"");
        }
        String tab = id(item, "tab", where, problems);
        String after = id(item, "after", where, problems);
        if (after != null && tab == null) {
            problems.add(where + ": \"after\" places it in a creative tab, so it needs a \"tab\" too");
        }
        return new Item(name, stack, durability, tool, bool(item, "fireResistant", where, problems), rarity,
                className(item, "behavior", where, problems), tab, after);
    }

    private static Tool tool(JsonElement value, String where, List<String> problems) {
        if (!value.isJsonObject()) {
            problems.add(where + ": \"tool\" must be an object, such as {\"kind\": \"axe\", \"material\": \"diamond\", \"damage\": 5.0, \"speed\": -3.0}");
            return null;
        }
        JsonObject tool = value.getAsJsonObject();
        unknownFields(tool, Set.of("kind", "material", "damage", "speed"), where + "'s tool", problems);
        String kind = string(tool, "kind", where + "'s tool", problems);
        if (kind == null || !TOOLS.contains(kind)) {
            problems.add(where + ": its tool's \"kind\" must be one of " + TOOLS);
        }
        String material = null;
        Material custom = null;
        JsonElement materialValue = tool.get("material");
        if (materialValue != null && materialValue.isJsonPrimitive() && materialValue.getAsJsonPrimitive().isString()) {
            material = materialValue.getAsString();
        } else if (materialValue != null && materialValue.isJsonObject()) {
            JsonObject own = materialValue.getAsJsonObject();
            String at = where + "'s tool material";
            unknownFields(own, MATERIAL_FIELDS, at, problems);
            Integer durability = integer(own, "durability", 1, Integer.MAX_VALUE, at, problems);
            String incorrectFor = id(own, "incorrectFor", at, problems);
            if (durability == null || !number(own.get("speed")) || incorrectFor == null) {
                problems.add(at + " needs \"durability\", \"speed\" and \"incorrectFor\", a block tag such as \"minecraft:incorrect_for_iron_tool\"");
            } else {
                custom = new Material(durability, own.get("speed").getAsFloat(),
                        number(own.get("attackDamageBonus")) ? own.get("attackDamageBonus").getAsFloat() : 0,
                        number(own.get("enchantability")) ? own.get("enchantability").getAsInt() : 0, incorrectFor, id(own, "repairWith", at, problems));
            }
        } else {
            problems.add(where + ": its tool's \"material\" must be a vanilla material's name, such as \"iron\" or \"diamond\", or a material of its own");
        }
        if (!number(tool.get("damage")) || !number(tool.get("speed"))) {
            problems.add(where + ": its tool needs \"damage\" and \"speed\", as vanilla's tools set them: a diamond axe has 5.0 and -3.0");
            return null;
        }
        return new Tool(kind, material, custom, tool.get("damage").getAsFloat(), tool.get("speed").getAsFloat());
    }

    private static List<Map.Entry<String, JsonElement>> entries(JsonObject root, String field, String source, List<String> problems) {
        JsonElement value = root.get(field);
        if (value == null) {
            return List.of();
        }
        if (!value.isJsonObject()) {
            problems.add(source + ": \"" + field + "\" must be an object, from each one's name to its settings");
            return List.of();
        }
        return new ArrayList<>(value.getAsJsonObject().entrySet());
    }

    private static JsonObject object(JsonElement value, String where, List<String> problems) {
        if (!value.isJsonObject()) {
            problems.add(where + " must be an object of its settings");
            return null;
        }
        return value.getAsJsonObject();
    }

    private static boolean checkName(String name, String where, List<String> problems) {
        if (!NAME.matcher(name).matches()) {
            problems.add(where + ": names take a-z, 0-9, _, ., / and -");
            return false;
        }
        return true;
    }

    private static void unknownFields(JsonObject object, Set<String> known, String where, List<String> problems) {
        for (String field : object.keySet()) {
            if (!known.contains(field)) {
                problems.add(where + ": unknown field \"" + field + "\"");
            }
        }
    }

    private static boolean number(JsonElement value) {
        return value instanceof JsonPrimitive primitive && primitive.isNumber();
    }

    private static String string(JsonObject object, String field, String where, List<String> problems) {
        JsonElement value = object.get(field);
        if (value == null) {
            return null;
        }
        if (!(value instanceof JsonPrimitive primitive) || !primitive.isString()) {
            problems.add(where + ": \"" + field + "\" must be a string");
            return null;
        }
        return value.getAsString();
    }

    private static String id(JsonObject object, String field, String where, List<String> problems) {
        String id = string(object, field, where, problems);
        if (id != null && !ID.matcher(id).matches()) {
            problems.add(where + ": \"" + field + "\" must be an id such as minecraft:stone; got \"" + id + "\"");
            return null;
        }
        return id;
    }

    private static String className(JsonObject object, String field, String where, List<String> problems) {
        String name = string(object, field, where, problems);
        if (name != null && !name.matches("[\\p{L}_$][\\p{L}\\p{N}_$]*(\\.[\\p{L}_$][\\p{L}\\p{N}_$]*)*")) {
            problems.add(where + ": \"" + field + "\" must be a class name, such as com.example.RubyLamp");
            return null;
        }
        return name;
    }

    private static boolean bool(JsonObject object, String field, String where, List<String> problems) {
        JsonElement value = object.get(field);
        if (value == null) {
            return false;
        }
        if (!(value instanceof JsonPrimitive primitive) || !primitive.isBoolean()) {
            problems.add(where + ": \"" + field + "\" must be true or false");
            return false;
        }
        return value.getAsBoolean();
    }

    private static Integer integer(JsonObject object, String field, int min, int max, String where, List<String> problems) {
        JsonElement value = object.get(field);
        if (value == null) {
            return null;
        }
        if (!number(value) || value.getAsDouble() != Math.rint(value.getAsDouble()) || value.getAsLong() < min || value.getAsLong() > max) {
            problems.add(where + ": \"" + field + "\" must be a whole number from " + min + (max == Integer.MAX_VALUE ? " up" : " to " + max));
            return null;
        }
        return value.getAsInt();
    }
}
