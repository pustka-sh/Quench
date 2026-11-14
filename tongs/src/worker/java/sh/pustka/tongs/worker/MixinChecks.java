package sh.pustka.tongs.worker;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import sh.pustka.tongs.worker.ClassIndex.AnnotationInfo;
import sh.pustka.tongs.worker.ClassIndex.ClassInfo;
import sh.pustka.tongs.worker.ClassIndex.MethodInfo;

/**
 * Checks a mod's Mixin configs and Mixin classes against the mod's classes and Minecraft, catching
 * at build time what Mixin would otherwise only report as the game starts: a config that's
 * missing or malformed, a listed class that isn't there or isn't a Mixin, a target class that
 * doesn't exist, an injector aimed at a method the target doesn't have, and other classes in a
 * Mixin package, which Mixin won't let anything load.
 */
final class MixinChecks {
    private static final String MIXIN = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final String PSEUDO = "Lorg/spongepowered/asm/mixin/Pseudo;";
    private static final Set<String> INJECTORS = Set.of(
            "Lorg/spongepowered/asm/mixin/injection/Inject;",
            "Lorg/spongepowered/asm/mixin/injection/Redirect;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyArg;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyArgs;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyConstant;");
    /** MixinExtras' injectors select their target methods the same way, if a mod brings it along. */
    private static final String MIXIN_EXTRAS_INJECTORS = "Lcom/llamalad7/mixinextras/injector/";
    /** Classes Mixin lets load from a Mixin package: custom injection points and selectors. */
    private static final List<String> LOADABLE_IN_MIXIN_PACKAGE = List.of(
            "org/spongepowered/asm/mixin/injection/InjectionPoint",
            "org/spongepowered/asm/mixin/injection/selectors/ITargetSelectorDynamic");
    // The keys Fabric's Mixin fork reads, from MixinConfig and its option classes
    private static final Set<String> CONFIG_KEYS = Set.of("parent", "target", "minVersion", "requiredFeatures",
            "compatibilityLevel", "required", "priority", "mixinPriority", "package", "mixins", "client", "server",
            "setSourceFile", "refmap", "refmapWrapper", "verbose", "plugin", "injectors", "overwrites");
    private static final Set<String> INJECTOR_KEYS = Set.of("defaultRequire", "defaultGroup", "namespace", "injectionPoints",
            "dynamicSelectors", "maxShiftBy");
    private static final Set<String> OVERWRITE_KEYS = Set.of("conformVisibility", "requireAnnotations");
    private static final Pattern COMPATIBILITY_LEVEL = Pattern.compile("JAVA_\\d+");
    private static final List<String> SIDES = List.of("mixins", "client", "server");

    private MixinChecks() {
    }

    /**
     * @param configs      the Mixin config files quench.mod.json lists
     * @param resourcesDir the mod's processed resources, where its configs are
     */
    static void check(List<String> configs, Path resourcesDir, ClassIndex classes, Report report) {
        Set<String> listedAnywhere = new HashSet<>();
        for (String config : configs) {
            checkConfig(config, resourcesDir, classes, report, listedAnywhere);
        }
        for (ClassInfo info : classes.own()) {
            if (info.annotation(MIXIN) != null && !listedAnywhere.contains(info.name())) {
                report.warn(info.binaryName() + " has @Mixin, but no Mixin config in quench.mod.json lists it, so it's never applied");
            }
        }
    }

    private static void checkConfig(String config, Path resourcesDir, ClassIndex classes, Report report, Set<String> listedAnywhere) {
        Path file = resourcesDir.resolve(config).normalize();
        if (!file.startsWith(resourcesDir) || !Files.isRegularFile(file)) {
            report.error("quench.mod.json lists the Mixin config " + config + ", which isn't in the mod's resources");
            return;
        }
        JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseString(Files.readString(file));
            if (!parsed.isJsonObject()) {
                report.error(config + " must be a JSON object");
                return;
            }
            root = parsed.getAsJsonObject();
        } catch (IOException | JsonParseException e) {
            report.error(config + " isn't valid JSON (" + e.getMessage() + ")");
            return;
        }

        for (String key : root.keySet()) {
            if (!CONFIG_KEYS.contains(key)) {
                report.warn(config + ": unknown key \"" + key + "\", which Mixin ignores");
            }
        }
        unknownKeys(root, "injectors", INJECTOR_KEYS, config, report);
        unknownKeys(root, "overwrites", OVERWRITE_KEYS, config, report);
        JsonElement level = root.get("compatibilityLevel");
        if (level != null && !(level.isJsonPrimitive() && COMPATIBILITY_LEVEL.matcher(level.getAsString()).matches())) {
            report.error(config + ": \"compatibilityLevel\" must be a Java version like \"JAVA_25\"; got " + level);
        }
        JsonElement plugin = root.get("plugin");
        if (plugin != null) {
            if (!plugin.isJsonPrimitive() || classes.find(plugin.getAsString().replace('.', '/')) == null) {
                report.error(config + ": the Mixin plugin " + plugin + " isn't a class in this mod or on its classpath");
            }
        }

        JsonElement packageElement = root.get("package");
        if (packageElement == null || !packageElement.isJsonPrimitive() || packageElement.getAsString().isBlank()) {
            report.error(config + ": \"package\" is missing; it names the package the config's Mixin classes are in");
            return;
        }
        String mixinPackage = packageElement.getAsString().replace('.', '/');
        Set<String> listed = new LinkedHashSet<>();
        for (String side : SIDES) {
            JsonElement list = root.get(side);
            if (list == null) {
                continue;
            }
            if (!list.isJsonArray()) {
                report.error(config + ": \"" + side + "\" must be a list of Mixin class names");
                continue;
            }
            for (JsonElement element : (JsonArray) list) {
                if (!element.isJsonPrimitive()) {
                    report.error(config + ": \"" + side + "\" must contain only class names");
                    continue;
                }
                String name = mixinPackage + "/" + element.getAsString().replace('.', '/');
                if (!listed.add(name)) {
                    report.warn(config + " lists " + element.getAsString() + " more than once");
                    continue;
                }
                checkMixin(config, side, element.getAsString(), name, classes, report);
            }
        }
        listedAnywhere.addAll(listed);

        // Mixin refuses to load anything else whose name starts with a Mixin package
        for (ClassInfo info : classes.own()) {
            if (!info.name().startsWith(mixinPackage + "/") || listed.contains(info.name()) || isNestedInAny(info.name(), listed)
                    || info.annotation(MIXIN) != null || LOADABLE_IN_MIXIN_PACKAGE.stream().anyMatch(type -> classes.isSubtype(info.name(), type))) {
                continue;
            }
            report.error(info.binaryName() + " is in the Mixin package " + mixinPackage.replace('/', '.') + " of " + config
                    + ", and Mixin won't let anything load a class there unless it's one of the config's Mixins; move it to another package");
        }
    }

    private static void checkMixin(String config, String side, String listedName, String name, ClassIndex classes, Report report) {
        ClassInfo mixin = classes.isOwn(name) ? classes.find(name) : null;
        if (mixin == null) {
            report.error(config + " lists " + listedName + " in \"" + side + "\", but " + name.replace('/', '.') + " isn't a class in this mod");
            return;
        }
        AnnotationInfo annotation = mixin.annotation(MIXIN);
        if (annotation == null) {
            report.error(config + " lists " + mixin.binaryName() + ", which has no @Mixin annotation");
            return;
        }
        List<String> targets = new ArrayList<>(annotation.classes("value"));
        for (String target : annotation.strings("targets")) {
            targets.add(target.replace('.', '/'));
        }
        if (targets.isEmpty()) {
            report.error(mixin.binaryName() + ": @Mixin names no target class");
            return;
        }
        boolean pseudo = mixin.annotation(PSEUDO) != null;
        List<ClassInfo> found = new ArrayList<>();
        for (String target : targets) {
            ClassInfo info = classes.find(target);
            if (info != null) {
                found.add(info);
            } else if (!pseudo) {
                report.error(mixin.binaryName() + ": @Mixin targets " + target.replace('/', '.')
                        + ", which isn't in Minecraft or on the mod's classpath");
            }
        }
        if (found.size() == targets.size()) {
            checkInjectors(mixin, found, classes, report);
        }
    }

    /** Each injector's {@code method} must name a method one of the Mixin's targets declares. */
    private static void checkInjectors(ClassInfo mixin, List<ClassInfo> targets, ClassIndex classes, Report report) {
        for (MethodInfo handler : mixin.methods()) {
            for (AnnotationInfo injector : handler.annotations()) {
                if (!INJECTORS.contains(injector.descriptor()) && !injector.descriptor().startsWith(MIXIN_EXTRAS_INJECTORS)) {
                    continue;
                }
                for (String selector : injector.strings("method")) {
                    Selector parsed = Selector.parse(selector);
                    if (parsed == null) {
                        continue;
                    }
                    List<ClassInfo> searched = targets;
                    if (parsed.owner() != null) {
                        ClassInfo owner = classes.find(parsed.owner());
                        if (owner == null) {
                            continue;
                        }
                        searched = List.of(owner);
                    }
                    if (searched.stream().anyMatch(target -> parsed.matchesAny(target.methods()))) {
                        continue;
                    }
                    String annotationName = injector.descriptor().substring(injector.descriptor().lastIndexOf('/') + 1,
                            injector.descriptor().length() - 1);
                    String message = mixin.binaryName() + "." + handler.name() + ": @" + annotationName + "'s method \"" + selector
                            + "\" isn't a method of " + names(searched) + suggestions(parsed.name(), searched);
                    if (Integer.valueOf(0).equals(injector.values().get("require"))) {
                        report.warn(message + " (allowed by require = 0)");
                    } else {
                        report.error(message);
                    }
                }
            }
        }
    }

    /** Close spellings of a method name among the targets' methods, to point out typos. */
    private static String suggestions(String name, List<ClassInfo> targets) {
        Set<String> close = new TreeSet<>();
        for (ClassInfo target : targets) {
            for (MethodInfo method : target.methods()) {
                // Constructors and static initializers are only suggested for selectors that look like one
                if (method.name().startsWith("<") != name.startsWith("<")) {
                    continue;
                }
                if (distance(name.toLowerCase(), method.name().toLowerCase()) <= 2) {
                    close.add(method.name());
                }
            }
        }
        return close.isEmpty() ? "" : "; did you mean " + String.join(" or ", close.stream().limit(3).map(n -> "\"" + n + "\"").toList()) + "?";
    }

    private static int distance(String a, String b) {
        if (Math.abs(a.length() - b.length()) > 2) {
            return 3;
        }
        int[] previous = new int[b.length() + 1];
        int[] current = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            previous[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            current[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int substitution = previous[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1);
                current[j] = Math.min(substitution, Math.min(previous[j] + 1, current[j - 1] + 1));
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[b.length()];
    }

    private static String names(List<ClassInfo> classes) {
        return String.join(" or ", classes.stream().map(ClassInfo::binaryName).toList());
    }

    private static boolean isNestedInAny(String name, Set<String> outer) {
        int dollar = name.indexOf('$');
        return dollar > 0 && outer.contains(name.substring(0, dollar));
    }

    private static void unknownKeys(JsonObject root, String key, Set<String> known, String config, Report report) {
        JsonElement options = root.get(key);
        if (options != null && options.isJsonObject()) {
            for (String option : options.getAsJsonObject().keySet()) {
                if (!known.contains(option)) {
                    report.warn(config + ": unknown key \"" + key + "." + option + "\", which Mixin ignores");
                }
            }
        }
    }

    /**
     * The plain forms of a Mixin target selector: {@code name}, {@code name(args)ret}, and either
     * with an owner, {@code Lowner;name(args)ret}. Wildcards, regular expressions and quantifiers
     * aren't checked.
     *
     * @param owner      internal name of the class the selector names, or null for the Mixin's targets
     * @param descriptor the full method descriptor, or null to match any
     */
    record Selector(String owner, String name, String descriptor) {

        static Selector parse(String selector) {
            String text = selector.strip();
            if (text.isEmpty() || text.startsWith("/") || text.contains("*") || text.contains("{") || text.contains(" ")) {
                return null;
            }
            String owner = null;
            int paren = text.indexOf('(');
            int semicolon = text.indexOf(';');
            if (text.startsWith("L") && semicolon > 0 && (paren < 0 || semicolon < paren)) {
                owner = text.substring(1, semicolon);
                text = text.substring(semicolon + 1);
                paren = text.indexOf('(');
            }
            if (text.contains(":") || text.contains(".")) {
                return null;
            }
            String name = paren < 0 ? text : text.substring(0, paren);
            String descriptor = paren < 0 ? null : text.substring(paren);
            if (name.isEmpty() || (descriptor != null && !descriptor.contains(")"))) {
                return null;
            }
            return new Selector(owner, name, descriptor);
        }

        boolean matchesAny(List<MethodInfo> methods) {
            for (MethodInfo method : methods) {
                if (method.name().equals(name) && (descriptor == null || matchesDescriptor(method.descriptor()))) {
                    return true;
                }
            }
            return false;
        }

        /** A descriptor without a return type, such as {@code (II)}, matches any return type. */
        private boolean matchesDescriptor(String actual) {
            return descriptor.endsWith(")") ? actual.startsWith(descriptor) : actual.equals(descriptor);
        }
    }
}
