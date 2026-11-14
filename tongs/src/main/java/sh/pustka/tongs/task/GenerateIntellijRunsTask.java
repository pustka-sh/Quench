package sh.pustka.tongs.task;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.TaskAction;
import org.gradle.api.tasks.UntrackedTask;

import sh.pustka.tongs.ide.IntellijRunConfig;
import sh.pustka.tongs.ide.LaunchSpec;

/**
 * Writes IntelliJ IDEA run configurations for the client and the dedicated server into the root
 * project's {@code .idea/runConfigurations}. They launch through Quench exactly as
 * {@code runClient} and {@code runServer} do, so IntelliJ's debugger and HotSwap work on the game.
 */
@UntrackedTask(because = "Writes IntelliJ's own files, which IntelliJ may change too")
public abstract class GenerateIntellijRunsTask extends DefaultTask {

    @Internal
    public abstract RegularFileProperty getClientSpec();

    @Internal
    public abstract RegularFileProperty getServerSpec();

    /** The IntelliJ module whose classpath the configurations use: the main source set's. */
    @Internal
    public abstract Property<String> getModule();

    /** What the configurations are called, before " Client" and " Server". */
    @Internal
    public abstract Property<String> getNamePrefix();

    @Internal
    public abstract DirectoryProperty getProjectDirectory();

    /**
     * The root project's folder, where IntelliJ keeps {@code .idea} when the build is opened as a
     * whole. A project opened on its own has a {@code .idea} of its own, which gets the
     * configurations too.
     */
    @Internal
    public abstract DirectoryProperty getRootDirectory();

    @TaskAction
    public void generate() throws IOException {
        LaunchSpec client = LaunchSpec.read(getClientSpec().get().getAsFile().toPath());
        LaunchSpec server = LaunchSpec.read(getServerSpec().get().getAsFile().toPath());
        Path project = getProjectDirectory().get().getAsFile().toPath();
        String prefix = getNamePrefix().get();

        // IntelliJ's module classpath is the client's. The server runs from Mojang's server jar,
        // as runServer does, so the client jar comes off and the server's own jars go on
        List<String> excluded = new ArrayList<>();
        for (String path : client.classpath()) {
            if (!server.classpath().contains(path) && isGameJar(path, "minecraft-client")) {
                excluded.add(path);
            }
        }
        List<String> added = new ArrayList<>();
        for (String path : server.classpath()) {
            if (!client.classpath().contains(path) && path.endsWith(".jar")) {
                added.add(path);
            }
        }

        List<IntellijRunConfig> configs = List.of(
                new IntellijRunConfig(prefix + " Client", getModule().get(), client, project, List.of("classes", "downloadAssets"), List.of(), List.of()),
                new IntellijRunConfig(prefix + " Server", getModule().get(), server, project, List.of("classes"), excluded, added));
        // Hot reload: Gradle rebuilds on every save and swaps the result into the running game
        String reload = prefix + " Hot Reload";
        String reloadXml = IntellijRunConfig.gradleXml(reload, project, List.of("reload"), "--continuous");
        for (Path idea : ideaFolders(getRootDirectory().get().getAsFile().toPath(), project)) {
            Path folder = idea.resolve("runConfigurations");
            Files.createDirectories(folder);
            for (IntellijRunConfig config : configs) {
                Path file = folder.resolve(IntellijRunConfig.fileName(config.name()));
                Files.writeString(file, config.toXml());
                getLogger().lifecycle("Tongs: wrote the IntelliJ run configuration \"{}\" to {}", config.name(), file);
            }
            Path file = folder.resolve(IntellijRunConfig.fileName(reload));
            Files.writeString(file, reloadXml);
            getLogger().lifecycle("Tongs: wrote the IntelliJ run configuration \"{}\" to {}", reload, file);
        }
    }

    /** Every IntelliJ project the configurations belong in: the root's and the project's own, or the root's if there are none yet. */
    public static List<Path> ideaFolders(Path root, Path project) {
        List<Path> folders = new ArrayList<>();
        for (Path folder : List.of(root.resolve(".idea"), project.resolve(".idea"))) {
            if (Files.isDirectory(folder) && !folders.contains(folder)) {
                folders.add(folder);
            }
        }
        if (folders.isEmpty()) {
            folders.add(root.resolve(".idea"));
        }
        return folders;
    }

    private static boolean isGameJar(String path, String module) {
        String name = Path.of(path).getFileName().toString();
        return name.startsWith(module + "-") && name.endsWith(".jar");
    }
}
