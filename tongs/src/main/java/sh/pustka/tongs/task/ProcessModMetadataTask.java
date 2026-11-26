package sh.pustka.tongs.task;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import javax.inject.Inject;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.FileCollection;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.IgnoreEmptyDirectories;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.Nested;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.SkipWhenEmpty;
import org.gradle.api.tasks.TaskAction;
import org.gradle.jvm.toolchain.JavaLauncher;
import org.gradle.workers.WorkQueue;
import org.gradle.workers.WorkerExecutor;

/**
 * Checks a mod's {@code quench.mod.json} and Mixin configs, and writes the {@code quench.mod.json}
 * that goes in the mod with its entrypoint index: every class that implements an initializer
 * interface is listed, so Quench never looks through a mod's classes for them.
 *
 * <p>The checks run on the mod's own Java, and {@code quench.mod.json} is read by the Quench
 * version the mod is built against, so the build and the game apply the same rules.
 */
@CacheableTask
public abstract class ProcessModMetadataTask extends DefaultTask {
    public static final String FILE = "quench.mod.json";

    /** The processed {@code quench.mod.json}; the task is skipped for a project without one. */
    @InputFiles
    @SkipWhenEmpty
    @IgnoreEmptyDirectories
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getModJson();

    /**
     * The mod's other JSON resources outside {@code assets} and {@code data}, where Mixin configs
     * are, so changing a config checks it again.
     */
    @InputFiles
    @IgnoreEmptyDirectories
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getConfigFiles();

    /** The processed resources folder, where Mixin configs are looked up by the names quench.mod.json gives. */
    @Internal
    public abstract DirectoryProperty getResourcesDirectory();

    @Classpath
    public abstract ConfigurableFileCollection getClassesDirs();

    /** What the mod compiles against, Minecraft included: where Mixin targets and entrypoints' supertypes are found. */
    @Classpath
    public abstract ConfigurableFileCollection getCompileClasspath();

    /** Quench, with Gson, for checking quench.mod.json with Quench's own parser. */
    @Classpath
    public abstract ConfigurableFileCollection getQuenchClasspath();

    /** Whether to add classes that implement an initializer interface to the entrypoints. */
    @Input
    public abstract Property<Boolean> getGenerateEntrypoints();

    /**
     * The Minecraft version the mod builds against. A mod that uses Minecraft's own classes or
     * Mixins gets it as {@code versionLocked} in its quench.mod.json.
     */
    @Input
    public abstract Property<String> getMinecraftVersion();

    /** What problems with quench.mod.json say they're about: the project's name. */
    @Internal
    public abstract Property<String> getSourceName();

    /** The Java to run the checks on: the mod's own, which the Class-File API and Quench need. */
    @Nested
    public abstract Property<JavaLauncher> getJavaLauncher();

    @OutputDirectory
    public abstract DirectoryProperty getOutputDirectory();

    @Inject
    protected abstract WorkerExecutor getWorkerExecutor();

    @TaskAction
    public void process() {
        File modJson = getModJson().getSingleFile();
        Path output = getOutputDirectory().file(FILE).get().getAsFile().toPath();
        Path resultFile = getTemporaryDir().toPath().resolve("result.json");

        JsonObject request = new JsonObject();
        request.addProperty("modJson", modJson.getAbsolutePath());
        request.addProperty("resourcesDir", getResourcesDirectory().get().getAsFile().getAbsolutePath());
        request.addProperty("output", output.toAbsolutePath().toString());
        request.add("classesDirs", paths(getClassesDirs()));
        request.add("classpath", paths(getCompileClasspath()));
        request.add("quenchClasspath", paths(getQuenchClasspath()));
        request.addProperty("generateEntrypoints", getGenerateEntrypoints().get());
        request.addProperty("minecraftVersion", getMinecraftVersion().get());
        request.addProperty("source", getSourceName().get());

        WorkQueue queue = getWorkerExecutor().processIsolation(spec -> {
            spec.getForkOptions().setExecutable(getJavaLauncher().get().getExecutablePath().getAsFile().getAbsolutePath());
            spec.getForkOptions().setMaxHeapSize("256m");
        });
        queue.submit(ModChecksAction.class, parameters -> {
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
        for (String warning : strings(result.getAsJsonArray("warnings"))) {
            getLogger().warn("Tongs: {}", warning);
        }
        List<String> errors = strings(result.getAsJsonArray("errors"));
        if (!errors.isEmpty()) {
            StringBuilder message = new StringBuilder(errors.size() == 1
                    ? "Quench can't load this mod because of a problem:"
                    : "Quench can't load this mod because of " + errors.size() + " problems:");
            errors.forEach(error -> message.append("\n  - ").append(error));
            throw new GradleException(message.toString());
        }
        for (Map.Entry<String, JsonElement> kind : result.getAsJsonObject("added").entrySet()) {
            getLogger().lifecycle("Tongs: added {} {} {} to quench.mod.json: {}", kind.getValue().getAsJsonArray().size(), kind.getKey(),
                    kind.getValue().getAsJsonArray().size() == 1 ? "entrypoint" : "entrypoints",
                    String.join(", ", strings(kind.getValue().getAsJsonArray())));
        }
        int listeners = result.has("listeners") ? result.get("listeners").getAsInt() : 0;
        if (listeners > 0) {
            getLogger().lifecycle("Tongs: indexed {} event {} in quench.mod.json", listeners, listeners == 1 ? "listener" : "listeners");
        }
        if (result.has("versionLocked")) {
            getLogger().lifecycle("Tongs: this mod is tied to Minecraft {}, since {}; a mod that uses only sh.pustka.quench.api isn't",
                    getMinecraftVersion().get(), result.get("versionLocked").getAsString());
        }
    }

    private static JsonArray paths(FileCollection files) {
        JsonArray array = new JsonArray();
        for (File file : files.getFiles()) {
            array.add(file.getAbsolutePath());
        }
        return array;
    }

    private static List<String> strings(JsonArray array) {
        List<String> strings = new ArrayList<>();
        if (array != null) {
            array.forEach(element -> strings.add(element.getAsString()));
        }
        return strings;
    }
}
