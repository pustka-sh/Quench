package sh.pustka.tongs.minecraft;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The machine the game runs on, named the way version JSON rules name it. */
public final class Platform {
    private static final Platform CURRENT = new Platform(detectOs(), detectArch());

    private final String os;
    private final String arch;
    private String version;

    private Platform(String os, String arch) {
        this.os = os;
        this.arch = arch;
    }

    public static Platform current() {
        return CURRENT;
    }

    /** A fixed platform, for tests. */
    static Platform of(String os, String arch, String version) {
        Platform platform = new Platform(os, arch);
        platform.version = version;
        return platform;
    }

    /** "windows", "osx" or "linux". */
    public String os() {
        return os;
    }

    /** "x86_64", "arm64", "x86" (32-bit), or the JVM's raw name for anything else. */
    public String arch() {
        return arch;
    }

    /** The OS version, including the build number on Windows, which version ranges compare against. */
    public synchronized String version() {
        if (version == null) {
            version = detectVersion(os);
        }
        return version;
    }

    private static String detectOs() {
        String name = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (name.startsWith("windows")) {
            return "windows";
        }
        if (name.startsWith("mac")) {
            return "osx";
        }
        return "linux";
    }

    private static String detectArch() {
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        return switch (arch) {
            case "amd64", "x86_64" -> "x86_64";
            case "aarch64", "arm64" -> "arm64";
            case "x86", "i386", "i486", "i586", "i686" -> "x86";
            default -> arch;
        };
    }

    private static String detectVersion(String os) {
        String version = System.getProperty("os.version", "");
        if (!os.equals("windows")) {
            return version;
        }
        // Java reports both Windows 10 and 11 as "10.0"; only the OS itself knows the build number
        try {
            Process process = new ProcessBuilder("cmd", "/c", "ver").redirectErrorStream(true).start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            Matcher matcher = Pattern.compile("(\\d+\\.\\d+\\.\\d+)").matcher(output);
            if (matcher.find()) {
                return matcher.group(1);
            }
        } catch (IOException ignored) {
            // Fall back to what Java reports
        }
        return version;
    }
}
