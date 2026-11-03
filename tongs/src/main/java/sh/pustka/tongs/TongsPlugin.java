package sh.pustka.tongs;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.gradle.StartParameter;
import org.gradle.api.NamedDomainObjectProvider;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.artifacts.ConfigurationContainer;
import org.gradle.api.artifacts.Dependency;
import org.gradle.api.artifacts.DependencyScopeConfiguration;
import org.gradle.api.artifacts.ExternalModuleDependency;
import org.gradle.api.artifacts.dsl.DependencyFactory;
import org.gradle.api.artifacts.repositories.MavenArtifactRepository;
import org.gradle.api.plugins.JavaLibraryPlugin;
import org.gradle.api.plugins.JavaPlugin;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.jvm.toolchain.JavaLanguageVersion;

import sh.pustka.tongs.minecraft.MinecraftProvider;
import sh.pustka.tongs.minecraft.VersionMeta;
import sh.pustka.tongs.task.DownloadAssetsTask;
import sh.pustka.tongs.task.RunClientTask;

/**
 * Tongs: sets up a Minecraft version for a Quench mod project and runs the game.
 *
 * <p>Minecraft 26.x ships unobfuscated, so there is no remapping step: the jar Mojang
 * publishes is the jar mods compile against.
 */
public final class TongsPlugin implements Plugin<Project> {
    public static final String GROUP = "tongs";
    public static final String QUENCH_CLIENT_MAIN = "sh.pustka.quench.launch.QuenchClient";

    @Override
    public void apply(Project project) {
        project.getPluginManager().apply(JavaLibraryPlugin.class);

        TongsExtension tongs = project.getExtensions().create("tongs", TongsExtension.class);
        tongs.getRunDirectory().convention(project.getLayout().getProjectDirectory().dir("run"));
        tongs.getUsername().convention("Dev");

        StartParameter start = project.getGradle().getStartParameter();
        Path cache = project.getGradle().getGradleUserHomeDir().toPath().resolve("caches").resolve("tongs");
        MinecraftProvider minecraft = new MinecraftProvider(cache, project.getLogger(), start.isOffline(), start.isRefreshDependencies());

        Provider<String> version = tongs.getMinecraftVersion();
        Provider<VersionMeta> meta = version.map(minecraft::meta);

        project.getRepositories().maven(repo -> {
            repo.setName("Tongs Minecraft");
            repo.setUrl(minecraft.repository().toUri());
            repo.metadataSources(MavenArtifactRepository.MetadataSources::mavenPom);
        });

        // Dependencies are declared lazily, so nothing downloads until a classpath is resolved
        DependencyFactory factory = project.getDependencyFactory();
        ConfigurationContainer configurations = project.getConfigurations();
        NamedDomainObjectProvider<DependencyScopeConfiguration> game = configurations.dependencyScope("minecraft", c -> {
            c.setDescription("The Minecraft client jar and the libraries mods compile against.");
            c.getDependencies().addAllLater(version.map(v -> dependencies(factory, minecraft.libraries(v).compile())));
        });
        NamedDomainObjectProvider<DependencyScopeConfiguration> natives = configurations.dependencyScope("minecraftNatives", c -> {
            c.setDescription("Minecraft's native libraries, needed only to run the game.");
            c.getDependencies().addAllLater(version.map(v -> dependencies(factory, minecraft.libraries(v).natives())));
        });
        NamedDomainObjectProvider<DependencyScopeConfiguration> quench = configurations.dependencyScope("quench", c ->
                c.setDescription("The Quench loader. When set, runClient starts the game through it instead of vanilla's main class."));
        // Extend the classpaths rather than compileOnly/runtimeOnly so Minecraft never ends
        // up in a published mod's dependency metadata
        for (String name : List.of(JavaPlugin.COMPILE_CLASSPATH_CONFIGURATION_NAME, JavaPlugin.TEST_COMPILE_CLASSPATH_CONFIGURATION_NAME)) {
            configurations.named(name, c -> c.extendsFrom(game.get(), quench.get()));
        }
        for (String name : List.of(JavaPlugin.RUNTIME_CLASSPATH_CONFIGURATION_NAME, JavaPlugin.TEST_RUNTIME_CLASSPATH_CONFIGURATION_NAME)) {
            configurations.named(name, c -> c.extendsFrom(game.get(), natives.get(), quench.get()));
        }

        JavaPluginExtension java = project.getExtensions().getByType(JavaPluginExtension.class);
        java.getToolchain().getLanguageVersion().convention(meta.map(m -> JavaLanguageVersion.of(m.javaMajorVersion())));

        TaskProvider<DownloadAssetsTask> downloadAssets = project.getTasks().register("downloadAssets", DownloadAssetsTask.class, task -> {
            task.setGroup(GROUP);
            task.setDescription("Downloads Minecraft's textures, sounds and language files.");
            task.getVersionJson().fileProvider(version.map(v -> minecraft.versionJson(v).toFile()));
            task.getAssetsDirectory().set(minecraft.assetsDirectory().toFile());
        });

        SourceSet main = java.getSourceSets().getByName(SourceSet.MAIN_SOURCE_SET_NAME);
        project.getTasks().register("runClient", RunClientTask.class, task -> {
            task.setGroup(GROUP);
            task.setDescription("Runs the Minecraft client with this project on the classpath, through Quench if it's a dependency.");
            task.dependsOn(downloadAssets);
            task.classpath(main.getRuntimeClasspath());
            task.getMainClass().convention(meta.map(m ->
                    quench.get().getDependencies().isEmpty() ? m.mainClass() : QUENCH_CLIENT_MAIN));
            task.getVersionJson().fileProvider(version.map(v -> minecraft.versionJson(v).toFile()));
            task.getAssetsDirectory().set(minecraft.assetsDirectory().toFile());
            task.getNativesDirectory().set(project.getLayout().getBuildDirectory().dir("tongs/natives"));
            task.getUsername().set(tongs.getUsername());
            task.getLauncherVersion().set(pluginVersion());
            task.setWorkingDir(tongs.getRunDirectory());
        });
    }

    private static List<Dependency> dependencies(DependencyFactory factory, List<String> notations) {
        List<Dependency> dependencies = new ArrayList<>();
        for (String notation : notations) {
            ExternalModuleDependency dependency = factory.create(notation);
            // The version JSON already lists every library, so pulling in POM dependencies
            // from another repository would only add jars the game doesn't ship with
            dependency.setTransitive(false);
            dependencies.add(dependency);
        }
        return dependencies;
    }

    private static String pluginVersion() {
        String version = TongsPlugin.class.getPackage().getImplementationVersion();
        return version != null ? version : "dev";
    }
}
