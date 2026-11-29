package sh.pustka.quench.installer;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Sets up a folder to run a dedicated server through Quench. Mojang ships the server as a bundler
 * jar that unpacks the real server and its libraries before it starts; the installer unpacks them
 * the same way, checking each against the SHA-256 the bundler lists, so the vanilla server never
 * has to run first. Then it writes {@code quench-server.jar}, a launch jar whose manifest puts
 * Quench, the server and its libraries on the class path, and start scripts with the server's JVM flags.
 */
final class ServerInstall {
    static final String LAUNCH_JAR = "quench-server.jar";
    static final String VANILLA_MAIN = "net.minecraft.server.Main";
    /** The Java that Minecraft 26.x, and so Quench, needs. */
    static final int JAVA = 25;

    private final Bundle bundle;
    private final Path directory;
    private final Log log;
    private final Mojang mojang;

    ServerInstall(Bundle bundle, Path directory, Log log, Mojang mojang) {
        this.bundle = bundle;
        this.directory = directory;
        this.log = log;
        this.mojang = mojang;
    }

    /**
     * @param serverJar Mojang's server jar to use, or null for {@code server.jar} in the folder, downloaded if it isn't there
     * @param cds       whether the start scripts keep a class data archive; see {@link JvmFlags#cds}
     */
    void install(Path serverJar, boolean cds) throws IOException {
        Files.createDirectories(directory);
        Path bundler = serverJar != null ? serverJar : directory.resolve("server.jar");
        if (Files.isRegularFile(bundler)) {
            log.info("Using the Minecraft server in " + bundler);
        } else if (serverJar != null) {
            throw new InstallException("There's no server jar at " + serverJar);
        } else {
            mojang.downloadServer(bundle.minecraft, bundler);
        }

        List<String> classpath = unpack(bundler);
        int copied = 0;
        for (Bundle.Library library : bundle.libraries) {
            byte[] bytes = bundle.read(library);
            if (Io.writeIfDifferent(Io.inside(directory.resolve("libraries"), library.path), bytes, Io.hash(bytes, "SHA-1"))) {
                copied++;
            }
            classpath.add("libraries/" + library.path);
        }
        log.info("Copied " + copied + " of Quench's " + bundle.libraries.size() + " jars into " + directory.resolve("libraries")
                + (copied < bundle.libraries.size() ? "; the others were already there" : ""));

        writeLaunchJar(classpath);
        writeScripts(cds);
        Files.createDirectories(directory.resolve("mods"));
        checkJava();
        log.info("Done. Start the server with run.bat on Windows or ./run.sh elsewhere, or with java -jar " + LAUNCH_JAR
                + " nogui. Mods go in " + directory.resolve("mods") + ". The first start writes eula.txt, where you accept"
                + " the Minecraft EULA (https://aka.ms/MinecraftEULA) before the server goes on.");
    }

    /**
     * Unpacks the bundler's server and libraries into {@code versions/} and {@code libraries/}, as
     * it would itself, and returns the class path it would run with, relative to the folder.
     */
    private List<String> unpack(Path bundler) throws IOException {
        try (ZipFile zip = new ZipFile(bundler.toFile())) {
            List<String[]> versions = list(zip, "META-INF/versions.list", bundler);
            List<String> ids = new ArrayList<String>();
            for (String[] version : versions) {
                ids.add(version[1]);
            }
            if (!ids.contains(bundle.minecraft)) {
                throw new InstallException(bundler.getFileName() + " is the Minecraft " + String.join(", ", ids) + " server, but this"
                        + " installer is for " + bundle.minecraft + ". Move it out of the way, or point --server-jar at a "
                        + bundle.minecraft + " server.");
            }
            String main = text(zip, "META-INF/main-class", bundler).trim();
            if (!VANILLA_MAIN.equals(main)) {
                throw new InstallException("The server's main class is " + main + ", not " + VANILLA_MAIN
                        + "; Mojang may have changed how it ships the server, and this installer doesn't know the new way");
            }
            List<String[]> libraries = list(zip, "META-INF/libraries.list", bundler);

            int written = 0;
            for (String[] version : versions) {
                written += extract(zip, "META-INF/versions/" + version[2], Io.inside(directory.resolve("versions"), version[2]), version[0]) ? 1 : 0;
            }
            for (String[] library : libraries) {
                written += extract(zip, "META-INF/libraries/" + library[2], Io.inside(directory.resolve("libraries"), library[2]), library[0]) ? 1 : 0;
            }
            int total = versions.size() + libraries.size();
            log.info("Unpacked " + written + " of the server's " + total + " jars, each checked against the SHA-256 Mojang lists"
                    + (written < total ? "; the others were already there" : ""));

            List<String> classpath = new ArrayList<String>();
            ZipEntry joined = zip.getEntry("META-INF/classpath-joined");
            if (joined != null) {
                for (String entry : text(zip, joined.getName(), bundler).trim().split(";")) {
                    if (!entry.isEmpty()) {
                        classpath.add(entry);
                    }
                }
            } else {
                for (String[] library : libraries) {
                    classpath.add("libraries/" + library[2]);
                }
                for (String[] version : versions) {
                    classpath.add("versions/" + version[2]);
                }
            }
            for (String entry : classpath) {
                if (!Files.isRegularFile(Io.inside(directory, entry))) {
                    throw new InstallException("The server's class path names " + entry + ", which the bundler doesn't hold");
                }
            }
            return classpath;
        } catch (java.util.zip.ZipException e) {
            throw new InstallException(bundler + " isn't a jar: " + e.getMessage(), e);
        }
    }

    /** Copies one bundled jar out unless it's already there with the right hash; returns whether it wrote. */
    private static boolean extract(ZipFile zip, String name, Path target, String sha256) throws IOException {
        if (Files.isRegularFile(target) && Io.hash(target, "SHA-256").equalsIgnoreCase(sha256)) {
            return false;
        }
        ZipEntry entry = zip.getEntry(name);
        if (entry == null) {
            throw new InstallException("The server jar lists " + name + " but doesn't hold it");
        }
        byte[] bytes;
        try (InputStream in = zip.getInputStream(entry)) {
            bytes = Io.readAll(in);
        }
        String actual = Io.hash(bytes, "SHA-256");
        if (!actual.equalsIgnoreCase(sha256)) {
            throw new InstallException("SHA-256 mismatch for " + name + " in the server jar: it lists " + sha256 + ", the file is " + actual
                    + ". The jar may be damaged; delete it and run the installer again to download it anew.");
        }
        Io.writeAtomically(target, bytes);
        return true;
    }

    /** A bundler list: one "sha256 TAB id TAB path" line per jar. */
    private static List<String[]> list(ZipFile zip, String name, Path bundler) throws IOException {
        List<String[]> entries = new ArrayList<String[]>();
        for (String line : text(zip, name, bundler).split("\r?\n")) {
            if (line.trim().isEmpty()) {
                continue;
            }
            String[] parts = line.split("\t");
            if (parts.length != 3) {
                throw new InstallException("Unexpected line in the server jar's " + name + ": " + line);
            }
            entries.add(parts);
        }
        return entries;
    }

    private static String text(ZipFile zip, String name, Path bundler) throws IOException {
        ZipEntry entry = zip.getEntry(name);
        if (entry == null) {
            throw new InstallException(bundler.getFileName() + " has no " + name + ", so it isn't a Minecraft server jar from Mojang"
                    + " (or Mojang changed how it ships the server)");
        }
        try (InputStream in = zip.getInputStream(entry)) {
            return new String(Io.readAll(in), StandardCharsets.UTF_8);
        }
    }

    private void writeLaunchJar(List<String> classpath) throws IOException {
        List<String> urls = new ArrayList<String>();
        for (String entry : classpath) {
            urls.add(relativeUrl(entry));
        }
        Manifest manifest = new Manifest();
        Attributes attributes = manifest.getMainAttributes();
        attributes.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        attributes.put(Attributes.Name.MAIN_CLASS, ServerLaunch.class.getName());
        // Relative to the jar itself, so the folder can move as a whole
        attributes.put(Attributes.Name.CLASS_PATH, String.join(" ", urls));
        // LWJGL and JNA need native access; Java 25 warns without it, and this is how a launch jar grants it
        attributes.putValue("Enable-Native-Access", "ALL-UNNAMED");
        attributes.putValue("Created-By", "Quench installer " + bundle.quench);

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (JarOutputStream jar = new JarOutputStream(bytes, manifest)) {
            String launch = ServerLaunch.class.getName().replace('.', '/') + ".class";
            jar.putNextEntry(new JarEntry(launch));
            try (InputStream in = ServerLaunch.class.getResourceAsStream("/" + launch)) {
                if (in == null) {
                    throw new IOException("The installer can't read its own " + launch);
                }
                jar.write(Io.readAll(in));
            }
            jar.closeEntry();
            // Beside the class, where it reads it from; Java 8 doesn't always give a class its Package
            String settings = launch.substring(0, launch.lastIndexOf('/') + 1) + ServerLaunch.SETTINGS;
            jar.putNextEntry(new JarEntry(settings));
            jar.write(("minecraft=" + bundle.minecraft + "\nquench=" + bundle.quench + "\njava=" + JAVA + "\n").getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
        }
        Io.writeAtomically(directory.resolve(LAUNCH_JAR), bytes.toByteArray());
        log.info("Wrote " + LAUNCH_JAR + ", which starts the server through Quench " + bundle.quench);
    }

    /** A relative path as the relative URL a manifest's Class-Path takes, with spaces and the like escaped. */
    static String relativeUrl(String path) {
        try {
            return new URI(null, null, path, null).getRawPath();
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Can't put " + path + " on a class path", e);
        }
    }

    private void writeScripts(boolean cds) throws IOException {
        String flags = String.join(" ", JvmFlags.server(cds));
        String about = "Starts the Minecraft " + bundle.minecraft + " server through Quench " + bundle.quench + ".";
        String options = "Your own JVM options, such as -Xmx4G, go in user_jvm_args.txt. What you type after the script goes to the server.";
        String bat = "@echo off\r\n"
                + "rem " + about + "\r\n"
                + "rem " + options + "\r\n"
                + "cd /d \"%~dp0\"\r\n"
                + "java @user_jvm_args.txt " + flags + " -jar " + LAUNCH_JAR + " nogui %*\r\n"
                + "pause\r\n";
        String sh = "#!/usr/bin/env sh\n"
                + "# " + about + "\n"
                + "# " + options + "\n"
                + "cd \"$(dirname \"$0\")\" || exit 1\n"
                + "exec java @user_jvm_args.txt " + flags + " -jar " + LAUNCH_JAR + " nogui \"$@\"\n";
        Io.writeAtomically(directory.resolve("run.bat"), bat.getBytes(StandardCharsets.UTF_8));
        Path run = directory.resolve("run.sh");
        Io.writeAtomically(run, sh.getBytes(StandardCharsets.UTF_8));
        try {
            Files.setPosixFilePermissions(run, PosixFilePermissions.fromString("rwxr-xr-x"));
        } catch (UnsupportedOperationException e) {
            // Windows has no execute bit; sh runs it anyway
        }

        Path userArgs = directory.resolve("user_jvm_args.txt");
        if (!Files.exists(userArgs)) {
            String text = "# JVM options for this server, which run.bat and run.sh pass to Java. Lines starting with # are comments.\n"
                    + "# Java gives the heap at most a quarter of the machine's memory by default. To set it yourself, take out the #:\n"
                    + "# -Xms2G\n"
                    + "# -Xmx4G\n";
            Io.writeAtomically(userArgs, text.getBytes(StandardCharsets.UTF_8));
            log.info("Wrote run.bat, run.sh, and user_jvm_args.txt for your own JVM options");
        } else {
            log.info("Wrote run.bat and run.sh, and kept your user_jvm_args.txt");
        }
    }

    /** Says so when the {@code java} the scripts start is missing or too old for the server. */
    private void checkJava() {
        Path java = javaOnPath();
        if (java == null) {
            log.info("Note: there's no java on the PATH here. The server needs Java " + JAVA + " or newer to start.");
            return;
        }
        String version;
        try {
            Process process = new ProcessBuilder(java.toString(), "-version").redirectErrorStream(true).start();
            String output = new String(Io.readAll(process.getInputStream()), StandardCharsets.UTF_8);
            process.waitFor(30, TimeUnit.SECONDS);
            int start = output.indexOf('"');
            int end = start < 0 ? -1 : output.indexOf('"', start + 1);
            if (end < 0) {
                return;
            }
            version = output.substring(start + 1, end);
        } catch (IOException e) {
            return;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        if (featureVersion(version) < JAVA) {
            log.info("Note: java on the PATH here (" + java + ") is Java " + version + ", and the server needs Java " + JAVA
                    + " or newer. Install it, or put its bin folder first on the PATH, before starting run.bat or run.sh.");
        }
    }

    /**
     * The java the scripts start: the first on the PATH, as cmd.exe and sh find it. Starting plain
     * "java" from here wouldn't do, since Windows looks in the running Java's own folder first.
     */
    static Path javaOnPath() {
        String path = System.getenv("PATH");
        if (path == null) {
            return null;
        }
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
        for (String folder : path.split(File.pathSeparator)) {
            String cleaned = folder.replace("\"", "").trim();
            if (cleaned.isEmpty()) {
                continue;
            }
            try {
                Path java = Paths.get(cleaned, windows ? "java.exe" : "java");
                if (Files.isRegularFile(java) && (windows || Files.isExecutable(java))) {
                    return java;
                }
            } catch (InvalidPathException e) {
                // A PATH entry that isn't a path; the shell skips it too
            }
        }
        return null;
    }

    /** 8 for "1.8.0_504", 25 for "25.0.1" or "25-ea"; 0 if it can't tell. */
    static int featureVersion(String version) {
        String[] parts = version.split("[._\\-+]");
        try {
            int first = Integer.parseInt(parts[0]);
            return first == 1 && parts.length > 1 ? Integer.parseInt(parts[1]) : first;
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
