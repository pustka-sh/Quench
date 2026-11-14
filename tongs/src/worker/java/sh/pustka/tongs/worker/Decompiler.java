package sh.pustka.tongs.worker;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.jetbrains.java.decompiler.main.Fernflower;
import org.jetbrains.java.decompiler.main.extern.IFernflowerLogger;
import org.jetbrains.java.decompiler.main.extern.IFernflowerPreferences;
import org.jetbrains.java.decompiler.main.extern.IResultSaver;

import sh.pustka.tongs.sources.LineMap;
import sh.pustka.tongs.sources.LineNumberRemapper;

/**
 * Decompiles Minecraft with Vineflower for genSources: writes the sources jar, the line map of
 * where each compiled line landed in the sources, and a copy of the jar whose line numbers match
 * the sources.
 *
 * <p>Runs in a worker process with Vineflower on its classpath; Tongs calls {@link #run} by reflection.
 */
public final class Decompiler {
    /** Sources jar entries get a fixed time, so the same input makes the same jar: 1980-02-01, as Gradle uses. */
    private static final long ENTRY_TIME = new GregorianCalendar(1980, Calendar.FEBRUARY, 1).getTimeInMillis();

    private Decompiler() {
    }

    /**
     * @param requestJson {@code jar}, the jar to decompile; {@code libraries}, the jars it uses, so
     *                    types resolve; {@code sources}, the sources jar to write, and {@code copies},
     *                    more paths for the same sources; {@code lineMap}; {@code lineMappedJar}; {@code
     *                    threads}; {@code log}, where Vineflower's warnings go
     * @return {@code classes}, how many source files were written, {@code mappedClasses},
     *         {@code warnings} and {@code errors}, Vineflower's counts
     */
    public static String run(String requestJson) throws IOException {
        JsonObject request = JsonParser.parseString(requestJson).getAsJsonObject();
        Path jar = Path.of(request.get("jar").getAsString());
        Path sources = Path.of(request.get("sources").getAsString());
        Path lineMapFile = Path.of(request.get("lineMap").getAsString());
        Path lineMappedJar = Path.of(request.get("lineMappedJar").getAsString());
        Path logFile = Path.of(request.get("log").getAsString());
        int threads = request.get("threads").getAsInt();

        Files.createDirectories(sources.getParent());
        Files.createDirectories(logFile.getParent());
        Path temp = Files.createTempFile(sources.getParent(), sources.getFileName().toString(), ".part");
        Map<String, int[]> mappings = new ConcurrentHashMap<>();
        int written;
        Log log;
        try {
            try (SourcesJar saver = new SourcesJar(temp, mappings); Log opened = new Log(logFile)) {
                log = opened;
                Map<String, Object> options = new HashMap<>();
                options.put(IFernflowerPreferences.DECOMPILE_GENERIC_SIGNATURES, "1");
                // Vineflower reports where each compiled line lands, which the line map is made from
                options.put(IFernflowerPreferences.BYTECODE_SOURCE_MAPPING, "1");
                options.put(IFernflowerPreferences.REMOVE_SYNTHETIC, "1");
                options.put(IFernflowerPreferences.REMOVE_BRIDGE, "1");
                options.put(IFernflowerPreferences.INDENT_STRING, "    ");
                options.put(IFernflowerPreferences.NEW_LINE_SEPARATOR, "1");
                options.put(IFernflowerPreferences.SKIP_EXTRA_FILES, "1");
                options.put(IFernflowerPreferences.INCLUDE_JAVA_RUNTIME, "current");
                options.put(IFernflowerPreferences.THREADS, Integer.toString(threads));
                options.put(IFernflowerPreferences.LOG_LEVEL, "warn");
                Fernflower fernflower = new Fernflower(saver, options, opened);
                fernflower.addSource(jar.toFile());
                for (JsonElement library : request.getAsJsonArray("libraries")) {
                    fernflower.addLibrary(Path.of(library.getAsString()).toFile());
                }
                try {
                    fernflower.decompileContext();
                } finally {
                    fernflower.clearContext();
                }
                written = saver.written();
            }

            LineMap lineMap = LineMap.of(mappings);
            lineMap.write(lineMapFile);
            LineNumberRemapper.remapJar(jar, lineMappedJar, lineMap);
            Files.move(temp, sources, StandardCopyOption.REPLACE_EXISTING);
            for (JsonElement copy : request.getAsJsonArray("copies")) {
                Path target = Path.of(copy.getAsString());
                Files.createDirectories(target.getParent());
                Files.copy(sources, target, StandardCopyOption.REPLACE_EXISTING);
            }

            JsonObject result = new JsonObject();
            result.addProperty("classes", written);
            result.addProperty("mappedClasses", lineMap.classCount());
            result.addProperty("warnings", log.warnings);
            result.addProperty("errors", log.errors);
            return result.toString();
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** Writes each decompiled class into the sources jar as Vineflower finishes it, from any of its threads. */
    private static final class SourcesJar implements IResultSaver {
        private final ZipOutputStream out;
        private final Map<String, int[]> mappings;
        private final Set<String> entries = new HashSet<>();

        SourcesJar(Path file, Map<String, int[]> mappings) throws IOException {
            this.out = new ZipOutputStream(Files.newOutputStream(file));
            this.mappings = mappings;
        }

        synchronized int written() {
            return entries.size();
        }

        @Override
        public synchronized void saveClassEntry(String path, String archiveName, String qualifiedName, String entryName, String content,
                                                int[] mapping) {
            if (content == null || !entries.add(entryName)) {
                return;
            }
            try {
                ZipEntry entry = new ZipEntry(entryName);
                entry.setTime(ENTRY_TIME);
                out.putNextEntry(entry);
                out.write(content.getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            if (mapping != null) {
                mappings.put(qualifiedName, mapping);
            }
        }

        @Override
        public void saveClassEntry(String path, String archiveName, String qualifiedName, String entryName, String content) {
            saveClassEntry(path, archiveName, qualifiedName, entryName, content, null);
        }

        @Override
        public void saveFolder(String path) {
        }

        @Override
        public void copyFile(String source, String path, String entryName) {
        }

        @Override
        public void saveClassFile(String path, String qualifiedName, String entryName, String content, int[] mapping) {
        }

        @Override
        public void createArchive(String path, String archiveName, Manifest manifest) {
        }

        @Override
        public void saveDirEntry(String path, String archiveName, String entryName) {
        }

        @Override
        public void copyEntry(String source, String path, String archiveName, String entry) {
        }

        @Override
        public void closeArchive(String path, String archiveName) {
        }

        @Override
        public synchronized void close() throws IOException {
            out.close();
        }
    }

    /** Vineflower's warnings and errors, written to a file and counted. */
    private static final class Log extends IFernflowerLogger implements AutoCloseable {
        private final Writer out;
        int warnings;
        int errors;

        Log(Path file) throws IOException {
            this.out = Files.newBufferedWriter(file, StandardCharsets.UTF_8);
        }

        @Override
        public void writeMessage(String message, Severity severity) {
            writeMessage(message, severity, null);
        }

        @Override
        public synchronized void writeMessage(String message, Severity severity, Throwable throwable) {
            if (!accepts(severity)) {
                return;
            }
            if (severity == Severity.ERROR) {
                errors++;
            } else if (severity == Severity.WARN) {
                warnings++;
            }
            try {
                out.write(severity + ": " + message + System.lineSeparator());
                if (throwable != null) {
                    StringWriter trace = new StringWriter();
                    throwable.printStackTrace(new PrintWriter(trace));
                    out.write(trace.toString());
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public synchronized void close() throws IOException {
            out.close();
        }
    }

}
