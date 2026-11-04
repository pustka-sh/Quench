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

    /** "client" or "server", recorded in the launch spec. */
    @Internal
    protected abstract String side();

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
        String devMod = getDevModPaths().getFiles().stream().filter(File::exists).map(File::getAbsolutePath)
                .collect(Collectors.joining(File.pathSeparator));
        if (!devMod.isEmpty()) {
            jvmArgs("-Dquench.devMod=" + devMod);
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
        spec.addProperty("java", getJavaLauncher().get().getExecutablePath().getAsFile().getAbsolutePath());
        spec.add("jvmArgs", array(getAllJvmArgs()));
        // A project without sources still lists its classes and resources folders; the JVM skips
        // missing entries, but a real install never has them and Fabric warns about them
        spec.add("classpath", array(getClasspath().getFiles().stream().filter(File::exists).map(File::getAbsolutePath).toList()));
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
