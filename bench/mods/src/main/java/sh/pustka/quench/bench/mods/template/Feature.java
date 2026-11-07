package sh.pustka.quench.bench.mods.template;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;

/**
 * Stands in for one of the classes a real mod loads as it starts. The generator copies it under
 * numbered names, and the mod loads each copy as it initializes, so it costs what loading,
 * patching and verifying a class of ordinary size costs.
 */
public final class Feature {
    private static final Map<String, Integer> SETTINGS = new HashMap<>();
    private static final List<Identifier> IDS = new ArrayList<>();
    private static int checksum;

    static {
        for (int i = 0; i < 16; i++) {
            SETTINGS.put("setting_" + i, i * 31 + 7);
        }
    }

    private Feature() {
    }

    public static void init() {
        String name = Feature.class.getSimpleName().toLowerCase(Locale.ROOT);
        for (int i = 0; i < 4; i++) {
            IDS.add(Identifier.fromNamespaceAndPath(TemplateMod.MOD_ID, name + "_" + i));
        }
        checksum = checksum() + clamp(describe().length(), 0, 64);
    }

    static int checksum() {
        int sum = 17;
        for (Map.Entry<String, Integer> setting : SETTINGS.entrySet()) {
            sum = sum * 31 + (setting.getKey().hashCode() ^ setting.getValue());
        }
        for (Identifier id : IDS) {
            sum += id.hashCode();
        }
        return sum;
    }

    static String describe() {
        StringBuilder text = new StringBuilder(Feature.class.getSimpleName()).append(':');
        IDS.forEach(id -> text.append(' ').append(id));
        return text.toString();
    }

    static int clamp(int value, int min, int max) {
        return Mth.clamp(value, min, max);
    }

    static int parse(String value, int fallback) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    static float scale(float value) {
        return Mth.lerp(0.25F, value, value * 2) + SETTINGS.getOrDefault("setting_" + parse(String.valueOf(checksum & 15), 0), 0);
    }
}
