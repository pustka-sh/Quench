package sh.pustka.tongs.task;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import java.util.stream.Collectors;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.JavaExec;
import org.gradle.work.DisableCachingByDefault;

/**
 * Base for the run tasks. With {@link #getLaunchSpecFile()} set, the task writes the exact
 * command it would run to a JSON file instead of starting the game, for the benchmark
 * harness and IDE run configurations.
 */
@DisableCachingByDefault(because = "Runs the game")
public abstract class GameRunTask extends JavaExec {

    /** Where to write the launch command instead of running it; unset to run the game. */
    @Internal
    public abstract RegularFileProperty getLaunchSpecFile();

    /**
     * The project's own classes and resources folders, passed to Quench as the mod being developed.
     * Left empty when the game runs without Quench.
     */
    @Internal
    public abstract ConfigurableFileCollection getDevModPaths();

    /**
     * Whether paths that don't exist yet stay in the command. IDE run configurations need them,
     * since they're written before the project is first built and used after; Quench skips a
     * missing mod folder anyway.
     */
    @Internal
    public abstract Property<Boolean> getKeepMissingPaths();

    /**
     * Quench's jar, to start as a Java agent for hot reload; unset to run without it. With it,
     * Quench is told to listen for Tongs' {@code reload} task.
     */
    @Internal
    public abstract Property<String> getHotReloadAgent();

    /** A java executable to run instead of the toolchain's, such as JetBrains Runtime for hot reload; unset for the toolchain's. */
    @Internal
    public abstract Property<String> getJavaExecutable();

    /** JVM flags only {@link #getJavaExecutable()} understands, passed only when it's set. */
    @Internal
    public abstract ListProperty<String> getJavaExecutableArgs();

    /** "client" or "server", recorded in the launch spec. */
    protected abstract String side();

    private boolean keeps(File file) {
        return getKeepMissingPaths().getOrElse(false) || file.exists();
    }

    /** Final changes to the command line before it runs or is written out. */
    protected void prepareLaunch() {
    }

    @Override
    public void exec() {
        try {
            Files.createDirectories(getWorkingDir().toPath());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        String devMod = getDevModPaths().getFiles().stream().filter(this::keeps).map(File::getAbsolutePath)
                .collect(Collectors.joining(File.pathSeparator));
        if (!devMod.isEmpty()) {
            jvmArgs("-Dquench.devMod=" + devMod);
        }
        String agent = getHotReloadAgent().getOrNull();
        if (agent != null) {
            jvmArgs("-javaagent:" + agent, "-Dquench.hotReload=true");
        }
        String java = getJavaExecutable().getOrNull();
        if (java != null) {
            setExecutable(java);
            jvmArgs(getJavaExecutableArgs().get());
        }
        prepareLaunch();
        if (getLaunchSpecFile().isPresent()) {
            writeLaunchSpec(getLaunchSpecFile().get().getAsFile().toPath());
        } else {
            super.exec();
        }
    }

    private void writeLaunchSpec(Path file) {
        JsonObject spec = new JsonObject();
        spec.addProperty("side", side());
        spec.addProperty("java", getJavaExecutable().isPresent()
                ? getJavaExecutable().get()
                : getJavaLauncher().get().getExecutablePath().getAsFile().getAbsolutePath());
        spec.add("jvmArgs", array(getAllJvmArgs()));
        // A project without sources still lists its classes and resources folders; the JVM skips
        // missing entries, but a real install never has them and Fabric warns about them
        spec.add("classpath", array(getClasspath().getFiles().stream().filter(this::keeps).map(File::getAbsolutePath).toList()));
        spec.addProperty("mainClass", getMainClass().get());
        spec.add("args", array(getArgs()));
        spec.addProperty("workingDir", getWorkingDir().getAbsolutePath());
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, new GsonBuilder().setPrettyPrinting().create().toJson(spec));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        getLogger().lifecycle("Tongs: wrote the {} launch command to {}", side(), file);
    }

    private static JsonArray array(List<String> values) {
        JsonArray array = new JsonArray();
        values.forEach(array::add);
        return array;
    }
}
