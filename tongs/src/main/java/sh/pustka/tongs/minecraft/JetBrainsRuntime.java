package sh.pustka.tongs.minecraft;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;

/**
 * Finds a JetBrains Runtime already on this machine, for hot reload: unlike other JVMs, it can
 * take new fields, methods and lambdas when a class is redefined. IntelliJ IDEA runs on one, so
 * most mod developers already have it; IntelliJ, its Toolbox and Gradle each keep them in known places.
 */
public final class JetBrainsRuntime {

    private JetBrainsRuntime() {
    }

    /** The newest JetBrains Runtime of this Java version found, as its home folder, or null. */
    public static Path find(int javaVersion) {
        return find(javaVersion, candidates(Path.of(System.getProperty("user.home")), System.getenv("LOCALAPPDATA"),
                System.getenv("ProgramFiles"), Platform.current().os()));
    }

    static Path find(int javaVersion, List<Path> candidates) {
        return candidates.stream()
                .filter(home -> matches(home, javaVersion))
                .max(Comparator.comparing((Path home) -> version(home)).thenComparing(Path::toString))
                .orElse(null);
    }

    /** Where JetBrains Runtimes usually are on this OS: in IDE installs and the folders that collect JDKs. */
    static List<Path> candidates(Path home, String localAppData, String programFiles, String os) {
        List<Path> candidates = new ArrayList<>();
        // JDKs IntelliJ downloaded, and JDKs Gradle provisioned as toolchains
        children(home.resolve(".jdks"), "jbr", candidates, "");
        children(home.resolve(".gradle").resolve("jdks"), "jetbrains", candidates, "");
        switch (os) {
            case "windows" -> {
                if (localAppData != null) {
                    children(Path.of(localAppData).resolve("Programs"), "IntelliJ IDEA", candidates, "jbr");
                    toolbox(Path.of(localAppData).resolve("JetBrains").resolve("Toolbox").resolve("apps"), candidates, "jbr");
                }
                if (programFiles != null) {
                    children(Path.of(programFiles).resolve("JetBrains"), "IntelliJ IDEA", candidates, "jbr");
                }
            }
            case "osx" -> {
                for (Path applications : List.of(Path.of("/Applications"), home.resolve("Applications"))) {
                    children(applications, "IntelliJ IDEA", candidates, "Contents/jbr/Contents/Home");
                }
                toolbox(home.resolve("Library/Application Support/JetBrains/Toolbox/apps"), candidates, "Contents/jbr/Contents/Home");
            }
            default -> {
                toolbox(home.resolve(".local/share/JetBrains/Toolbox/apps"), candidates, "jbr");
                children(Path.of("/opt"), "idea", candidates, "jbr");
                children(Path.of("/snap"), "intellij-idea", candidates, "current/jbr");
            }
        }
        return candidates;
    }

    /** Toolbox keeps each IDE in a folder of its own, either directly or one folder per build. */
    private static void toolbox(Path apps, List<Path> candidates, String runtime) {
        children(apps, "", candidates, runtime);
        if (Files.isDirectory(apps)) {
            try (DirectoryStream<Path> ides = Files.newDirectoryStream(apps, Files::isDirectory)) {
                for (Path ide : ides) {
                    children(ide, "", candidates, runtime);
                }
            } catch (IOException e) {
                // Not readable: nothing found there
            }
        }
    }

    private static void children(Path folder, String prefix, List<Path> candidates, String runtime) {
        if (!Files.isDirectory(folder)) {
            return;
        }
        try (DirectoryStream<Path> children = Files.newDirectoryStream(folder, child -> Files.isDirectory(child)
                && child.getFileName().toString().toLowerCase().startsWith(prefix.toLowerCase()))) {
            for (Path child : children) {
                candidates.add(runtime.isEmpty() ? child : child.resolve(runtime));
            }
        } catch (IOException e) {
            // Not readable: nothing found there
        }
    }

    /** Whether the folder is a JetBrains Runtime of this Java version, by its {@code release} file, with a java executable. */
    public static boolean matches(Path home, int javaVersion) {
        Properties release = release(home);
        String implementor = unquote(release.getProperty("IMPLEMENTOR", ""));
        String version = unquote(release.getProperty("JAVA_VERSION", ""));
        return implementor.startsWith("JetBrains") && (version.equals(Integer.toString(javaVersion)) || version.startsWith(javaVersion + "."))
                && Files.isRegularFile(executable(home));
    }

    /** The java executable in a Java home. */
    public static Path executable(Path home) {
        return home.resolve("bin").resolve(Platform.current().os().equals("windows") ? "java.exe" : "java");
    }

    private static Runtime.Version version(Path home) {
        try {
            return Runtime.Version.parse(unquote(release(home).getProperty("JAVA_VERSION", "0")));
        } catch (IllegalArgumentException e) {
            return Runtime.Version.parse("0");
        }
    }

    private static Properties release(Path home) {
        Properties properties = new Properties();
        Path file = home.resolve("release");
        if (Files.isRegularFile(file)) {
            try (var in = Files.newBufferedReader(file)) {
                properties.load(in);
            } catch (IOException | IllegalArgumentException e) {
                // Unreadable: not a Java home this can use
            }
        }
        return properties;
    }

    private static String unquote(String value) {
        return value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"") ? value.substring(1, value.length() - 1) : value;
    }
}
