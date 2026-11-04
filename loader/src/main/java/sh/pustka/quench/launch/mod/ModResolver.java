package sh.pustka.quench.launch.mod;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decides which of the found mods load, and refuses to start if any of them can't: missing or
 * wrong-version dependencies, mods that break each other, or two mods with one id. Every problem
 * is collected and reported together in plain language, never one per launch.
 */
public final class ModResolver {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");

    /** Things mods can depend on that aren't mods themselves. */
    public record BuiltIn(String id, String name, Version version) {
    }

    private ModResolver() {
    }

    /**
     * @param side "client" or "server"; mods for the other side are left out, not reported
     * @return the mods to load, in a stable order
     */
    public static List<ModCandidate> resolve(List<ModCandidate> candidates, List<BuiltIn> builtIns, String side) throws ModLoadingException {
        List<String> problems = new ArrayList<>();
        Map<String, BuiltIn> builtInById = new LinkedHashMap<>();
        builtIns.forEach(builtIn -> builtInById.put(builtIn.id(), builtIn));

        Map<String, ModCandidate> mods = new LinkedHashMap<>();
        for (ModCandidate candidate : candidates) {
            ModMetadata mod = candidate.metadata();
            if (!mod.runsOn(side)) {
                LOGGER.info("Not loading {} on the {}: it's {}-only", mod.name(), side, mod.environment());
                continue;
            }
            if (builtInById.containsKey(mod.id())) {
                problems.add(mod.name() + " (" + mod.source() + ") uses the id \"" + mod.id() + "\", which belongs to "
                        + builtInById.get(mod.id()).name() + "; mods can't use it");
                continue;
            }
            ModCandidate other = mods.putIfAbsent(mod.id(), candidate);
            if (other != null) {
                problems.add("Two mods have the id \"" + mod.id() + "\": " + other.metadata().source() + " and " + mod.source()
                        + "; remove one of them");
            }
        }

        for (ModCandidate candidate : mods.values()) {
            ModMetadata mod = candidate.metadata();
            for (Map.Entry<String, VersionRange> dependency : mod.depends().entrySet()) {
                String id = dependency.getKey();
                VersionRange range = dependency.getValue();
                Found found = find(id, mods, builtInById);
                if (found == null) {
                    problems.add(mod.name() + " needs " + describe(id, range) + ", which isn't installed");
                } else if (found.version() == null) {
                    problems.add(mod.name() + " needs " + found.name() + " " + range + ", but Quench can't tell which version this is");
                } else if (!range.contains(found.version())) {
                    problems.add(mod.name() + " needs " + found.name() + " " + range + "; you have " + found.version());
                }
            }
            for (Map.Entry<String, VersionRange> conflict : mod.breaks().entrySet()) {
                Found found = find(conflict.getKey(), mods, builtInById);
                if (found != null && found.version() != null && conflict.getValue().contains(found.version())) {
                    problems.add(mod.name() + " doesn't work with " + found.name() + " " + found.version() + "; remove one of them");
                }
            }
        }

        if (!problems.isEmpty()) {
            throw new ModLoadingException(problems);
        }
        return List.copyOf(mods.values());
    }

    private record Found(String name, Version version) {
    }

    private static Found find(String id, Map<String, ModCandidate> mods, Map<String, BuiltIn> builtIns) {
        BuiltIn builtIn = builtIns.get(id);
        if (builtIn != null) {
            return new Found(builtIn.name(), builtIn.version());
        }
        ModCandidate mod = mods.get(id);
        return mod == null ? null : new Found(mod.metadata().name(), mod.metadata().version());
    }

    /** "the mod \"fabric-api\"" or "the mod \"fabric-api\" 2.x" for a dependency that isn't there. */
    private static String describe(String id, VersionRange range) {
        return "the mod \"" + id + "\"" + (range.toString().equals("*") ? "" : " " + range);
    }
}
