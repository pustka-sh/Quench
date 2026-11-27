package sh.pustka.quench.impl.crash;

import java.io.File;
import java.io.IOException;
import java.net.JarURLConnection;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.CrashReport;
import net.minecraft.SystemReport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.FabricUtil;
import org.spongepowered.asm.mixin.extensibility.IMixinConfig;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.mixin.transformer.ClassInfo;

import sh.pustka.quench.impl.Mods;

/**
 * Crash reports that name the mod. Patched vanilla code calls in here:
 * <ul>
 *   <li>as each crash report is made, to work out which mod it points at ({@link CrashBlame}) and
 *       add what Quench knows to its system details: every mod loaded, and what points at which;</li>
 *   <li>as a report is written, to put the verdict in one line at the top;</li>
 *   <li>on the client, just before the game exits from a crash, to show Quench's crash window,
 *       which runs as a process of its own, since the game's is ending.</li>
 * </ul>
 * Nothing here may make a crash worse, so every hook swallows its own failures.
 */
public final class QuenchCrashes {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");
    /** Classes that are never a mod's: Java's, Minecraft's, its libraries', and Quench's launch code. */
    private static final List<String> NOT_MODS = List.of("java.", "javax.", "jdk.", "sun.", "com.sun.", "net.minecraft.", "com.mojang.",
            "org.lwjgl.", "com.google.", "it.unimi.", "io.netty.", "org.slf4j.", "org.apache.", "org.spongepowered.", "org.objectweb.",
            "oshi.", "com.ibm.", "org.joml.", "sh.pustka.quench.launch.", "sh.pustka.quench.api.");
    private static final String QUENCH_CODE = "sh.pustka.quench.impl.";
    private static final Map<CrashReport, CrashBlame.Verdict> VERDICTS = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<String, Optional<String>> OWNERS = new ConcurrentHashMap<>();

    private QuenchCrashes() {
    }

    /** Called at the end of the patched {@code CrashReport} constructor. */
    public static void onCrashReport(CrashReport report) {
        try {
            CrashBlame.Verdict verdict = CrashBlame.blame(report.getException(), SOURCES);
            VERDICTS.put(report, verdict);
            SystemReport system = report.getSystemReport();
            system.setDetail("Quench Mods", modList());
            system.setDetail("Suspected Mods", evidence(verdict));
            if (!verdict.nothingFound()) {
                LOGGER.error("Quench: {}", headline(report, verdict));
            }
        } catch (Throwable e) {
            LOGGER.warn("Quench couldn't work out what caused this crash", e);
        }
    }

    /**
     * Whose code a stack frame is, as crash reports decide it: a mod's id for its own class or a
     * Mixin handler it injected, {@code quench} for Quench's own game-side code, or null for
     * Minecraft's, Java's and libraries'. The tick profiler sorts its samples with it.
     */
    public static String ownerOfFrame(String className, String methodName) {
        String owner = SOURCES.ownerOf(CrashBlame.outerName(className));
        return owner != null ? owner : CrashBlame.injectedBy(methodName, SOURCES);
    }

    /** Called at the start of the patched {@code CrashReport.getFriendlyReport}, with its extra header lines. */
    public static List<String> headerLines(CrashReport report, List<String> lines) {
        try {
            CrashBlame.Verdict verdict = VERDICTS.get(report);
            if (verdict == null) {
                return lines;
            }
            List<String> withQuench = new ArrayList<>(lines);
            withQuench.add("Quench: " + headline(report, verdict));
            return withQuench;
        } catch (Throwable e) {
            return lines;
        }
    }

    /**
     * Called by the patched {@code Minecraft.saveReportAndShutdownSoundManager} once the report is
     * saved, just before the game exits. {@code -Dquench.crashWindow=false} leaves the window out.
     */
    public static void onClientCrash(File gameDirectory, CrashReport report) {
        if ("false".equalsIgnoreCase(System.getProperty("quench.crashWindow"))) {
            return;
        }
        try {
            CrashBlame.Verdict verdict = VERDICTS.computeIfAbsent(report, r -> CrashBlame.blame(r.getException(), SOURCES));
            Path jar = codeSource("sh/pustka/quench/launch/CrashWindow.class");
            if (jar == null || report.getSaveFile() == null) {
                return;
            }
            boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
            Path java = Path.of(System.getProperty("java.home"), "bin", windows ? "javaw.exe" : "java");
            List<String> command = new ArrayList<>(List.of(java.toString(), "-cp", jar.toString(), "sh.pustka.quench.launch.CrashWindow",
                    "--headline", headline(report, verdict), "--report", report.getSaveFile().toAbsolutePath().toString(),
                    "--game-dir", gameDirectory.getAbsolutePath()));
            Mods.LoadedMod culprit = verdict.certain() ? mod(verdict.culprits().getFirst()) : null;
            Path modJar = culprit == null || culprit.paths().size() != 1 ? null : culprit.paths().getFirst();
            // Only a jar in the mods folder can be switched off; a mod in development can't
            if (modJar != null && Files.isRegularFile(modJar) && modJar.toAbsolutePath().getParent().equals(gameDirectory.toPath().toAbsolutePath().resolve("mods"))) {
                command.addAll(List.of("--disable", modJar.toAbsolutePath().toString(), "--mod-name", culprit.name()));
            }
            new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        } catch (Throwable e) {
            LOGGER.warn("Couldn't show Quench's crash window", e);
        }
    }

    private static String headline(CrashReport report, CrashBlame.Verdict verdict) {
        return CrashBlame.headline(verdict, report.getTitle(), QuenchCrashes::displayName);
    }

    private static String displayName(String id) {
        if (id.equals(CrashBlame.QUENCH)) {
            return "Quench";
        }
        Mods.LoadedMod mod = mod(id);
        return mod == null ? id : mod.name() + " (" + id + ")";
    }

    private static Mods.LoadedMod mod(String id) {
        return Mods.all().stream().filter(mod -> mod.id().equals(id)).findFirst().orElse(null);
    }

    /** "1 mod" and a line per mod, indented the way the system details continue a line. */
    private static String modList() {
        List<Mods.LoadedMod> mods = Mods.all();
        StringBuilder text = new StringBuilder(mods.size() == 1 ? "1 mod" : mods.size() + " mods");
        for (Mods.LoadedMod mod : mods) {
            text.append("\n\t\t").append(mod.id()).append(' ').append(mod.version()).append(": ").append(mod.name());
            if (!mod.paths().isEmpty()) {
                text.append(", from ").append(mod.paths().getFirst());
            }
        }
        return text.toString();
    }

    /** The verdict, then the first few reasons for it. */
    private static String evidence(CrashBlame.Verdict verdict) {
        if (verdict.nothingFound()) {
            return "none; no mod's code or Mixins are in the stack trace";
        }
        StringBuilder text = new StringBuilder();
        text.append(verdict.certain() ? "" : "unclear, most likely first: ")
                .append(String.join(", ", verdict.culprits().stream().map(QuenchCrashes::displayName).toList()));
        Set<String> lines = new LinkedHashSet<>();
        for (CrashBlame.Evidence found : verdict.evidence()) {
            String who = displayName(found.modId());
            lines.add(switch (found.kind()) {
                case CODE -> who + "'s code: " + found.where();
                case MIXIN_HANDLER -> who + "'s Mixin, injected into " + found.where();
                case ENTRYPOINT, LISTENER -> found.where();
                case MIXIN_TARGET -> who + " changed " + found.where();
            });
        }
        lines.stream().limit(10).forEach(line -> text.append("\n\t\t").append(line));
        if (lines.size() > 10) {
            text.append("\n\t\t").append("and ").append(lines.size() - 10).append(" more");
        }
        return text.toString();
    }

    /** Where Quench's game-side code and each mod's classes come from. */
    private static final CrashBlame.Sources SOURCES = new CrashBlame.Sources() {
        @Override
        public String ownerOf(String className) {
            if (className.startsWith(QUENCH_CODE)) {
                return CrashBlame.QUENCH;
            }
            for (String prefix : NOT_MODS) {
                if (className.startsWith(prefix)) {
                    return null;
                }
            }
            return OWNERS.computeIfAbsent(className, name -> Optional.ofNullable(findOwner(name))).orElse(null);
        }

        @Override
        public Map<String, List<String>> mixinsOn(String className) {
            if (Mods.all().stream().allMatch(mod -> mod.mixins().isEmpty())) {
                // No mod has Mixins, so Mixin never started and has nothing to say
                return Map.of();
            }
            ClassInfo info = ClassInfo.fromCache(className.replace('.', '/'));
            if (info == null) {
                return Map.of();
            }
            Map<String, List<String>> byMod = new LinkedHashMap<>();
            for (IMixinInfo mixin : info.getAppliedMixins()) {
                IMixinConfig config = mixin.getConfig();
                String modId = config.getSource() != null ? config.getSource().getId() : FabricUtil.getModId(config);
                byMod.computeIfAbsent(modId, id -> new ArrayList<>()).add(config.getName() + ":" + mixin.getName());
            }
            return byMod;
        }

        @Override
        public boolean isMod(String id) {
            return mod(id) != null;
        }
    };

    /** The mod whose jar or folder a class was loaded from, or null. */
    private static String findOwner(String className) {
        Path source = codeSource(className.replace('.', '/') + ".class");
        if (source == null) {
            return null;
        }
        for (Mods.LoadedMod mod : Mods.all()) {
            for (Path path : mod.paths()) {
                Path root = path.toAbsolutePath().normalize();
                if (Files.isDirectory(root) ? source.startsWith(root) : source.equals(root)) {
                    return mod.id();
                }
            }
        }
        return null;
    }

    /** The jar a resource is in, or the resource's own path in a folder; null if it can't be found. */
    private static Path codeSource(String resource) {
        URL url = Mods.class.getClassLoader().getResource(resource);
        if (url == null) {
            return null;
        }
        try {
            if (url.getProtocol().equals("jar")) {
                return Path.of(((JarURLConnection) url.openConnection()).getJarFileURL().toURI()).toAbsolutePath().normalize();
            }
            if (url.getProtocol().equals("file")) {
                Path file = Path.of(url.toURI()).toAbsolutePath().normalize();
                // For the crash window's class, the folder it's under is the class path
                return resource.endsWith("CrashWindow.class") ? rootOf(file, resource) : file;
            }
        } catch (IOException | URISyntaxException | RuntimeException e) {
            return null;
        }
        return null;
    }

    private static Path rootOf(Path file, String resource) {
        Path root = file;
        for (int i = 0; i < resource.split("/").length; i++) {
            root = root.getParent();
        }
        return root;
    }
}
