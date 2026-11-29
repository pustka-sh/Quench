package sh.pustka.quench.bench;

import java.io.IOException;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * What a session ran on and with, written into results.json so anyone reading the raw results can
 * see the conditions behind them: the machine (CPU, memory, OS, GPU and driver, power plan, display),
 * and for each profile its exact launch command and a SHA-256 of every jar on its classpath and in
 * its mods folder. Each lookup is best effort: what can't be read on this OS is left out.
 */
final class Environment {
    private Environment() {
    }

    static JsonObject machine() {
        JsonObject machine = new JsonObject();
        machine.addProperty("summary", Report.machineSummary());
        machine.addProperty("threads", Runtime.getRuntime().availableProcessors());
        if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os) {
            machine.addProperty("memoryBytes", os.getTotalMemorySize());
        }
        machine.addProperty("os", System.getProperty("os.name") + " " + System.getProperty("os.version") + " (" + System.getProperty("os.arch") + ")");
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        if (os.startsWith("windows")) {
            windows(machine);
        } else if (os.startsWith("mac")) {
            String displays = command("system_profiler", "SPDisplaysDataType");
            if (displays != null) {
                machine.addProperty("graphics", displays.strip());
            }
        } else {
            String gpus = command("sh", "-c", "lspci 2>/dev/null | grep -Ei 'vga|3d|display'");
            if (gpus != null && !gpus.isBlank()) {
                machine.addProperty("graphics", gpus.strip());
            }
            String governor = read(Path.of("/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor"));
            if (governor != null) {
                machine.addProperty("cpuGovernor", governor.strip());
            }
        }
        return machine;
    }

    /** GPUs with their driver versions and the current display mode, the OS build, and the active power plan. */
    private static void windows(JsonObject machine) {
        String gpus = command("powershell", "-NoProfile", "-NonInteractive", "-Command",
                "Get-CimInstance Win32_VideoController | Select-Object Name, DriverVersion, DriverDate, "
                        + "CurrentHorizontalResolution, CurrentVerticalResolution, CurrentRefreshRate | ConvertTo-Json -Compress");
        if (gpus != null && !gpus.isBlank()) {
            try {
                var parsed = JsonParser.parseString(gpus.strip());
                JsonArray list = new JsonArray();
                if (parsed.isJsonArray()) {
                    list = parsed.getAsJsonArray();
                } else {
                    list.add(parsed);
                }
                machine.add("gpus", list);
            } catch (RuntimeException e) {
                machine.addProperty("gpus", gpus.strip());
            }
        }
        String build = command("powershell", "-NoProfile", "-NonInteractive", "-Command",
                "(Get-CimInstance Win32_OperatingSystem | ForEach-Object { $_.Caption + ' ' + $_.Version })");
        if (build != null && !build.isBlank()) {
            machine.addProperty("osBuild", build.strip());
        }
        String power = command("powercfg", "/getactivescheme");
        if (power != null && !power.isBlank()) {
            int open = power.indexOf('(');
            int close = power.lastIndexOf(')');
            machine.addProperty("powerPlan", open >= 0 && close > open ? power.substring(open + 1, close) : power.strip());
        }
    }

    /**
     * One profile as it was launched: the command, and a checksum of every jar it loads, so a
     * result names the exact loader, game and mod builds it measured.
     */
    static JsonObject profile(LaunchSpec spec) {
        JsonObject profile = new JsonObject();
        profile.addProperty("side", spec.side());
        profile.addProperty("java", spec.java());
        profile.add("jvmArgs", strings(spec.jvmArgs()));
        profile.addProperty("mainClass", spec.mainClass());
        profile.add("args", strings(spec.args()));
        JsonArray classpath = new JsonArray();
        for (String entry : spec.classpath()) {
            classpath.add(file(Path.of(entry)));
        }
        profile.add("classpath", classpath);
        JsonArray mods = new JsonArray();
        Path folder = Path.of(spec.workingDir()).resolve("mods");
        if (Files.isDirectory(folder)) {
            try (Stream<Path> files = Files.list(folder)) {
                for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                    mods.add(file(file));
                }
            } catch (IOException e) {
                profile.addProperty("modsError", e.toString());
            }
        }
        profile.add("mods", mods);
        return profile;
    }

    private static JsonObject file(Path path) {
        JsonObject file = new JsonObject();
        file.addProperty("name", path.getFileName().toString());
        try {
            if (Files.isRegularFile(path)) {
                file.addProperty("bytes", Files.size(path));
                file.addProperty("sha256", sha256(path));
            } else {
                file.addProperty("directory", Files.isDirectory(path));
            }
        } catch (IOException e) {
            file.addProperty("error", e.toString());
        }
        return file;
    }

    private static String sha256(Path path) throws IOException {
        try (InputStream in = Files.newInputStream(path)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[1 << 16];
            for (int read; (read = in.read(buffer)) > 0; ) {
                digest.update(buffer, 0, read);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static JsonArray strings(List<String> values) {
        JsonArray array = new JsonArray();
        values.forEach(array::add);
        return array;
    }

    static JsonObject options(Map<String, Object> options) {
        JsonObject json = new JsonObject();
        options.forEach((key, value) -> {
            switch (value) {
                case Number number -> json.addProperty(key, number);
                case Boolean bool -> json.addProperty(key, bool);
                case List<?> list -> {
                    JsonArray array = new JsonArray();
                    list.forEach(item -> array.add(String.valueOf(item)));
                    json.add(key, array);
                }
                case Map<?, ?> map -> {
                    Map<String, Object> nested = new LinkedHashMap<>();
                    map.forEach((name, item) -> nested.put(String.valueOf(name), item));
                    json.add(key, options(nested));
                }
                default -> json.addProperty(key, String.valueOf(value));
            }
        });
        return json;
    }

    private static String read(Path path) {
        try {
            return Files.isRegularFile(path) ? Files.readString(path) : null;
        } catch (IOException e) {
            return null;
        }
    }

    /** A command's output, or null if it couldn't run or took over 20 s. */
    private static String command(String... command) {
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            process.getOutputStream().close();
            byte[] output = process.getInputStream().readAllBytes();
            if (!process.waitFor(20, TimeUnit.SECONDS) || process.exitValue() != 0) {
                process.destroyForcibly();
                return null;
            }
            return new String(output, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }
}
