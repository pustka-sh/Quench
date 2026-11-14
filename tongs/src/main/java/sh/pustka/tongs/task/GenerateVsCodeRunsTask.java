package sh.pustka.tongs.task;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import com.google.gson.JsonObject;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.TaskAction;
import org.gradle.api.tasks.UntrackedTask;

import sh.pustka.tongs.ide.LaunchSpec;
import sh.pustka.tongs.ide.VsCodeLaunch;

/**
 * Adds launch configurations for the client and the dedicated server to the root project's
 * {@code .vscode/launch.json}, with a task in {@code .vscode/tasks.json} that builds the mod and
 * downloads the game's assets before each launch. They start the game through Quench exactly as
 * {@code runClient} and {@code runServer} do.
 */
@UntrackedTask(because = "Merges into VS Code's own files, which their owner may change too")
public abstract class GenerateVsCodeRunsTask extends DefaultTask {

    @Internal
    public abstract RegularFileProperty getClientSpec();

    @Internal
    public abstract RegularFileProperty getServerSpec();

    /** The Gradle project's path, such as {@code :example-mod}, for running its tasks from the root. */
    @Internal
    public abstract Property<String> getProjectPath();

    /** The project's name, as VS Code's Java extension knows it, and the start of each configuration's name. */
    @Internal
    public abstract Property<String> getProjectName();

    /** The root project's folder: the folder VS Code opens. */
    @Internal
    public abstract DirectoryProperty getWorkspaceDirectory();

    @TaskAction
    public void generate() throws IOException {
        LaunchSpec client = LaunchSpec.read(getClientSpec().get().getAsFile().toPath());
        LaunchSpec server = LaunchSpec.read(getServerSpec().get().getAsFile().toPath());
        String name = getProjectName().get();
        String path = getProjectPath().get();
        String prefix = path.equals(":") ? ":" : path + ":";
        Path vscode = getWorkspaceDirectory().get().getAsFile().toPath().resolve(".vscode");

        String clientTask = name + ": build and download assets";
        String serverTask = name + ": build";
        // Hot reload runs in the background: Gradle rebuilds on every save and swaps the result into the running game
        JsonObject hotReload = VsCodeLaunch.gradleTask(name + ": hot reload", List.of(prefix + "reload", "--continuous"));
        hotReload.addProperty("isBackground", true);
        VsCodeLaunch.merge(vscode.resolve("tasks.json"), "tasks", "label", "2.0.0", List.of(
                VsCodeLaunch.gradleTask(clientTask, List.of(prefix + "classes", prefix + "downloadAssets")),
                VsCodeLaunch.gradleTask(serverTask, List.of(prefix + "classes")),
                hotReload));
        VsCodeLaunch.merge(vscode.resolve("launch.json"), "configurations", "name", "0.2.0", List.of(
                VsCodeLaunch.configuration(name + " Client", name, client, clientTask),
                VsCodeLaunch.configuration(name + " Server", name, server, serverTask)));
        getLogger().lifecycle("Tongs: added \"{} Client\" and \"{} Server\" to {}", name, name, vscode.resolve("launch.json"));
    }
}
