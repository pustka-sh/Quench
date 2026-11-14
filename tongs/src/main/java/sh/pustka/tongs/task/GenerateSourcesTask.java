package sh.pustka.tongs.task;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

import javax.inject.Inject;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.services.BuildService;
import org.gradle.api.services.BuildServiceParameters;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.TaskAction;
import org.gradle.api.tasks.UntrackedTask;
import org.gradle.jvm.toolchain.JavaLauncher;
import org.gradle.workers.WorkQueue;
import org.gradle.workers.WorkerExecutor;

/**
 * Decompiles the Minecraft client with Vineflower, so IDEs show its sources, and makes a copy of
 * the jar whose line numbers match them, so a debugger stopped in Minecraft's code shows the right
 * line. Everything goes into Tongs' shared cache, made once per Minecraft version and decompiler,
 * whichever project asks first.
 */
@UntrackedTask(because = "Writes into Tongs' shared cache, and checks for itself whether that's done already")
public abstract class GenerateSourcesTask extends DefaultTask {

    /** Lets only one decompile run at a time, so projects in one build share the first one's work. */
    public abstract static class Lock implements BuildService<BuildServiceParameters.None> {
    }

    @Internal
    public abstract Property<String> getMinecraftVersion();

    /** What the sources are made with; when it changes, they're made again. */
    @Internal
    public abstract Property<String> getStamp();

    @Internal
    public abstract RegularFileProperty getStampFile();

    @Internal
    public abstract RegularFileProperty getClientJar();

    /** The jars Minecraft uses, so the decompiler knows their types. */
    @Internal
    public abstract ConfigurableFileCollection getLibraries();

    @Internal
    public abstract RegularFileProperty getSourcesJar();

    /** The same sources next to Mojang's own jar. */
    @Internal
    public abstract RegularFileProperty getClientSourcesJar();

    @Internal
    public abstract RegularFileProperty getLineMap();

    @Internal
    public abstract RegularFileProperty getLineMappedJar();

    @Internal
    public abstract RegularFileProperty getLog();

    /** Vineflower and its libraries. */
    @Internal
    public abstract ConfigurableFileCollection getDecompilerClasspath();

    @Internal
    public abstract Property<JavaLauncher> getJavaLauncher();

    /** The decompiler's heap; decompiling all of Minecraft at once takes a few gigabytes. */
    @Internal
    public abstract Property<String> getMaxHeapSize();

    @Inject
    protected abstract WorkerExecutor getWorkerExecutor();

    @TaskAction
    public void generate() throws IOException {
        Path stampFile = getStampFile().get().getAsFile().toPath();
        String stamp = getStamp().get();
        String version = getMinecraftVersion().get();
        Path sources = getSourcesJar().get().getAsFile().toPath();
        if (Files.isRegularFile(stampFile) && Files.readString(stampFile).equals(stamp) && Files.isRegularFile(sources)
                && Files.isRegularFile(getLineMappedJar().get().getAsFile().toPath())) {
            getLogger().lifecycle("Tongs: Minecraft {}'s sources are already made: {}", version, sources);
            return;
        }
        // Gone until everything else is in place, so a failed run never counts as made
        Files.deleteIfExists(stampFile);

        JsonObject request = new JsonObject();
        request.addProperty("jar", path(getClientJar()));
        JsonArray libraries = new JsonArray();
        for (File library : getLibraries().getFiles()) {
            libraries.add(library.getAbsolutePath());
        }
        request.add("libraries", libraries);
        request.addProperty("sources", sources.toAbsolutePath().toString());
        JsonArray copies = new JsonArray();
        copies.add(path(getClientSourcesJar()));
        request.add("copies", copies);
        request.addProperty("lineMap", path(getLineMap()));
        request.addProperty("lineMappedJar", path(getLineMappedJar()));
        request.addProperty("log", path(getLog()));
        request.addProperty("threads", Runtime.getRuntime().availableProcessors());

        getLogger().lifecycle("Tongs: decompiling Minecraft {} with Vineflower; this takes a minute or two, once per version", version);
        long start = System.nanoTime();
        Path resultFile = getTemporaryDir().toPath().resolve("result.json");
        WorkQueue queue = getWorkerExecutor().processIsolation(spec -> {
            spec.getClasspath().from(getDecompilerClasspath());
            spec.getForkOptions().setExecutable(getJavaLauncher().get().getExecutablePath().getAsFile().getAbsolutePath());
            spec.getForkOptions().setMaxHeapSize(getMaxHeapSize().get());
        });
        queue.submit(DecompileAction.class, parameters -> {
            parameters.getRequest().set(request.toString());
            parameters.getResultFile().set(resultFile.toFile());
        });
        queue.await();

        JsonObject result;
        try {
            result = JsonParser.parseString(Files.readString(resultFile)).getAsJsonObject();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Files.createDirectories(stampFile.getParent());
        Files.writeString(stampFile, stamp);
        getLogger().lifecycle("Tongs: decompiled Minecraft {} into {} source files in {} s. Vineflower's {} warnings and {} errors are in {}",
                version, result.get("classes").getAsInt(), (System.nanoTime() - start) / 1_000_000_000,
                result.get("warnings").getAsInt(), result.get("errors").getAsInt(), path(getLog()));
        getLogger().lifecycle("Tongs: the sources are in {}. Reload the Gradle project in your IDE to attach them", sources);
    }

    private static String path(RegularFileProperty file) {
        return file.get().getAsFile().getAbsolutePath();
    }
}
