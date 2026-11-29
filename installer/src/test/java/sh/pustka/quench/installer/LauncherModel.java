package sh.pustka.quench.installer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the official launcher does with an installed version, for the tests: it reads the version,
 * merges in the version it inherits from, keeps the libraries and arguments whose rules allow this
 * machine, and builds the class path. Libraries the launcher folder doesn't have are looked up in
 * a second repository with the same layout, Tongs' cache, so the tests needn't download the game.
 */
final class LauncherModel {
    private static final String OS = detectOs();
    private static final String ARCH = detectArch();
    private static String osVersion;

    /** A version resolved through its parent, as the launcher would start it. */
    record Launch(String mainClass, List<Path> classpath, List<Object> jvmArguments, List<Object> gameArguments,
                  List<Object> defaultUserJvmArguments, String assetIndex) {
    }

    private LauncherModel() {
    }

    static Map<String, Object> version(Path minecraft, String id) throws IOException {
        Path file = minecraft.resolve("versions").resolve(id).resolve(id + ".json");
        return Json.object(Json.parse(Files.readString(file)), file.toString());
    }

    /**
     * @param fallback  a Maven-layout repository for libraries the launcher folder lacks
     * @param clientJar the parent version's game jar, when the launcher folder doesn't have it
     */
    static Launch resolve(Path minecraft, String id, Path fallback, Path clientJar) throws IOException {
        Map<String, Object> child = version(minecraft, id);
        String parentId = (String) child.get("inheritsFrom");
        Map<String, Object> parent = parentId == null ? Map.of() : version(minecraft, parentId);

        String mainClass = (String) (child.get("mainClass") != null ? child.get("mainClass") : parent.get("mainClass"));
        Set<Path> classpath = new LinkedHashSet<>();
        for (Map<String, Object> version : List.of(child, parent)) {
            Object libraries = version.get("libraries");
            if (!(libraries instanceof List<?> list)) {
                continue;
            }
            for (Object entry : list) {
                Map<String, Object> library = Json.object(entry, "library");
                if (!allows(library.get("rules")) || !matchesArch((String) library.get("name"))) {
                    continue;
                }
                String path = artifactPath(library);
                Path inFolder = minecraft.resolve("libraries").resolve(path);
                classpath.add(Files.isRegularFile(inFolder) ? inFolder : fallback.resolve(path));
            }
        }
        String jarOwner = parentId != null ? parentId : id;
        Path jar = minecraft.resolve("versions").resolve(jarOwner).resolve(jarOwner + ".jar");
        classpath.add(Files.isRegularFile(jar) ? jar : clientJar);

        return new Launch(mainClass, List.copyOf(classpath), arguments(parent, child, "jvm"), arguments(parent, child, "game"),
                arguments(parent, Map.of(), "default-user-jvm"), (String) parent.get("assets"));
    }

    /** The parent's arguments of a kind, then the child's, as the launcher appends them. */
    private static List<Object> arguments(Map<String, Object> parent, Map<String, Object> child, String kind) {
        List<Object> all = new ArrayList<>();
        for (Map<String, Object> version : List.of(parent, child)) {
            if (version.get("arguments") instanceof Map<?, ?> arguments && arguments.get(kind) instanceof List<?> list) {
                all.addAll(list);
            }
        }
        return all;
    }

    /** Arguments whose rules allow this machine, with no features on, and their ${placeholders} filled in. */
    static List<String> select(List<Object> arguments, Map<String, String> values) {
        List<String> selected = new ArrayList<>();
        for (Object argument : arguments) {
            if (argument instanceof String text) {
                selected.add(fill(text, values));
            } else {
                Map<String, Object> conditional = Json.object(argument, "argument");
                if (allows(conditional.get("rules"))) {
                    Object value = conditional.get("value");
                    if (value instanceof List<?> list) {
                        list.forEach(item -> selected.add(fill((String) item, values)));
                    } else {
                        selected.add(fill((String) value, values));
                    }
                }
            }
        }
        return selected;
    }

    private static String fill(String text, Map<String, String> values) {
        Matcher matcher = Pattern.compile("\\$\\{([^}]+)}").matcher(text);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String value = values.get(matcher.group(1));
            if (value == null) {
                throw new IllegalArgumentException("No value for ${" + matcher.group(1) + "} in " + text);
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(value));
        }
        return matcher.appendTail(out).toString();
    }

    private static String artifactPath(Map<String, Object> library) {
        if (library.get("downloads") instanceof Map<?, ?> downloads && downloads.get("artifact") instanceof Map<?, ?> artifact
                && artifact.get("path") instanceof String path) {
            return path;
        }
        return ClientInstall.mavenPath((String) library.get("name"));
    }

    /**
     * The launcher puts every Windows build of each native jar on the class path, and LWJGL picks
     * one at run time. Tongs only downloads this machine's, so the others are left out here.
     */
    private static boolean matchesArch(String name) {
        String[] parts = name.split(":");
        if (parts.length < 4) {
            return true;
        }
        String classifier = parts[3];
        if (classifier.endsWith("-arm64") || classifier.endsWith("-aarch_64")) {
            return ARCH.equals("arm64");
        }
        if (classifier.endsWith("-x86_64")) {
            return ARCH.equals("x86_64");
        }
        return true;
    }

    /** No rules allow; otherwise the last matching rule decides, and none matching disallows. Features are all off. */
    static boolean allows(Object rules) {
        if (!(rules instanceof List<?> list) || list.isEmpty()) {
            return true;
        }
        boolean allowed = false;
        for (Object entry : list) {
            Map<String, Object> rule = Json.object(entry, "rule");
            if (matches(rule)) {
                allowed = "allow".equals(rule.get("action"));
            }
        }
        return allowed;
    }

    private static boolean matches(Map<String, Object> rule) {
        if (rule.get("os") instanceof Map<?, ?> os) {
            if (os.get("name") != null && !os.get("name").equals(OS)) {
                return false;
            }
            if (os.get("arch") != null && !os.get("arch").equals(ARCH)) {
                return false;
            }
            if (os.get("versionRange") instanceof Map<?, ?> range) {
                if (range.get("min") instanceof String min && compare(osVersion(), min) < 0) {
                    return false;
                }
                if (range.get("max") instanceof String max && compare(osVersion(), max) >= 0) {
                    return false;
                }
            }
        }
        if (rule.get("features") instanceof Map<?, ?> features) {
            for (Object wanted : features.values()) {
                if (Boolean.TRUE.equals(wanted)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static int compare(String a, String b) {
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

    private static String detectOs() {
        String name = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        return name.startsWith("windows") ? "windows" : name.startsWith("mac") ? "osx" : "linux";
    }

    private static String detectArch() {
        return switch (System.getProperty("os.arch", "").toLowerCase(Locale.ROOT)) {
            case "amd64", "x86_64" -> "x86_64";
            case "aarch64", "arm64" -> "arm64";
            case "x86", "i386", "i486", "i586", "i686" -> "x86";
            default -> System.getProperty("os.arch");
        };
    }

    /** The OS version with Windows' build number, which Java leaves out ("10.0" for Windows 10 and 11). */
    private static synchronized String osVersion() {
        if (osVersion == null) {
            osVersion = System.getProperty("os.version", "");
            if (OS.equals("windows")) {
                try {
                    Process process = new ProcessBuilder("cmd", "/c", "ver").redirectErrorStream(true).start();
                    Matcher matcher = Pattern.compile("(\\d+\\.\\d+\\.\\d+)")
                            .matcher(new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
                    if (matcher.find()) {
                        osVersion = matcher.group(1);
                    }
                } catch (IOException e) {
                    // Java's own answer is close enough
                }
            }
        }
        return osVersion;
    }
}
