package sh.pustka.tongs;

import java.io.File;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.gradle.StartParameter;
import org.gradle.api.Action;
import org.gradle.api.NamedDomainObjectProvider;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.artifacts.ConfigurationContainer;
import org.gradle.api.artifacts.Dependency;
import org.gradle.api.artifacts.DependencyScopeConfiguration;
import org.gradle.api.artifacts.ExternalModuleDependency;
import org.gradle.api.artifacts.ResolvableConfiguration;
import org.gradle.api.artifacts.dsl.DependencyFactory;
import org.gradle.api.artifacts.repositories.MavenArtifactRepository;
import org.gradle.api.attributes.AttributeContainer;
import org.gradle.api.attributes.Bundling;
import org.gradle.api.attributes.Category;
import org.gradle.api.attributes.LibraryElements;
import org.gradle.api.attributes.Usage;
import org.gradle.api.attributes.java.TargetJvmEnvironment;
import org.gradle.api.file.Directory;
import org.gradle.api.file.FileCollection;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.plugins.JavaLibraryPlugin;
import org.gradle.api.plugins.JavaPlugin;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.jvm.tasks.Jar;
import org.gradle.jvm.toolchain.JavaLanguageVersion;
import org.gradle.jvm.toolchain.JavaToolchainService;
import org.gradle.language.jvm.tasks.ProcessResources;

import sh.pustka.tongs.minecraft.MinecraftProvider;
import sh.pustka.tongs.minecraft.VersionMeta;
import sh.pustka.tongs.task.DownloadAssetsTask;
import sh.pustka.tongs.task.ProcessModMetadataTask;
import sh.pustka.tongs.task.RunClientTask;
import sh.pustka.tongs.task.RunServerTask;

/**
 * Tongs: sets up a Minecraft version for a Quench mod project and runs the game.
 *
 * <p>Minecraft 26.x ships unobfuscated, so there is no remapping step: the jar Mojang
 * publishes is the jar mods compile against.
 */
public final class TongsPlugin implements Plugin<Project> {
    public static final String GROUP = "tongs";
    public static final String QUENCH_CLIENT_MAIN = "sh.pustka.quench.launch.QuenchClient";
    public static final String QUENCH_SERVER_MAIN = "sh.pustka.quench.launch.QuenchServer";

    @Override
    public void apply(Project project) {
        project.getPluginManager().apply(JavaLibraryPlugin.class);

        TongsExtension tongs = project.getExtensions().create("tongs", TongsExtension.class);
        tongs.getRunDirectory().convention(project.getLayout().getProjectDirectory().dir("run"));
        tongs.getServerRunDirectory().convention(tongs.getRunDirectory().dir("server"));
        tongs.getUsername().convention("Dev");
        tongs.getGenerateEntrypoints().convention(true);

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
        // Quench's own dependencies: Fabric's Mixin fork, and ASM from Maven Central
        project.getRepositories().maven(repo -> {
            repo.setName("Fabric");
            repo.setUrl("https://maven.fabricmc.net/");
            repo.content(content -> content.includeGroup("net.fabricmc"));
        });
        project.getRepositories().mavenCentral();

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
        NamedDomainObjectProvider<DependencyScopeConfiguration> server = configurations.dependencyScope("minecraftServer", c -> {
            c.setDescription("The unpacked dedicated server jar and its libraries, needed only by runServer.");
            c.getDependencies().addAllLater(version.map(v -> dependencies(factory, minecraft.server(v).runtime())));
        });
        NamedDomainObjectProvider<DependencyScopeConfiguration> quench = configurations.dependencyScope("quench", c ->
                c.setDescription("The Quench loader. When set, the run tasks start the game through it instead of vanilla's main class."));
        // Extend the classpaths rather than compileOnly/runtimeOnly so Minecraft never ends
        // up in a published mod's dependency metadata
        for (String name : List.of(JavaPlugin.COMPILE_CLASSPATH_CONFIGURATION_NAME, JavaPlugin.TEST_COMPILE_CLASSPATH_CONFIGURATION_NAME)) {
            configurations.named(name, c -> c.extendsFrom(game.get(), quench.get()));
        }
        for (String name : List.of(JavaPlugin.RUNTIME_CLASSPATH_CONFIGURATION_NAME, JavaPlugin.TEST_RUNTIME_CLASSPATH_CONFIGURATION_NAME)) {
            configurations.named(name, c -> c.extendsFrom(game.get(), natives.get(), quench.get()));
        }
        // The dedicated server runs from its own jar, so it gets a classpath without the client
        ObjectFactory objects = project.getObjects();
        NamedDomainObjectProvider<ResolvableConfiguration> serverRuntime = configurations.resolvable("serverRuntimeClasspath", c -> {
            c.setDescription("Runtime classpath for runServer: this project's dependencies, Quench, and the dedicated server.");
            c.extendsFrom(server.get(), quench.get(),
                    configurations.getByName(JavaPlugin.IMPLEMENTATION_CONFIGURATION_NAME),
                    configurations.getByName(JavaPlugin.RUNTIME_ONLY_CONFIGURATION_NAME));
            c.attributes(attributes -> javaRuntime(attributes, objects));
        });
        NamedDomainObjectProvider<ResolvableConfiguration> quenchClasspath = configurations.resolvable("quenchClasspath", c -> {
            c.setDescription("Quench and the libraries it runs with, for checking quench.mod.json at build time.");
            c.extendsFrom(quench.get());
            c.attributes(attributes -> javaRuntime(attributes, objects));
        });

        JavaPluginExtension java = project.getExtensions().getByType(JavaPluginExtension.class);
        java.getToolchain().getLanguageVersion().convention(meta.map(m -> JavaLanguageVersion.of(m.javaMajorVersion())));
        JavaToolchainService toolchains = project.getExtensions().getByType(JavaToolchainService.class);

        TaskProvider<DownloadAssetsTask> downloadAssets = project.getTasks().register("downloadAssets", DownloadAssetsTask.class, task -> {
            task.setGroup(GROUP);
            task.setDescription("Downloads Minecraft's textures, sounds and language files.");
            task.getVersionJson().fileProvider(version.map(v -> minecraft.versionJson(v).toFile()));
            task.getAssetsDirectory().set(minecraft.assetsDirectory().toFile());
        });

        SourceSet main = java.getSourceSets().getByName(SourceSet.MAIN_SOURCE_SET_NAME);
        Provider<Directory> modMetadataDir = project.getLayout().getBuildDirectory().dir("tongs/mod");
        TaskProvider<ProcessResources> processResources = project.getTasks().named(main.getProcessResourcesTaskName(), ProcessResources.class);
        FileCollection processedResources = project.files(processResources);
        TaskProvider<ProcessModMetadataTask> processModMetadata = project.getTasks().register("processModMetadata", ProcessModMetadataTask.class, task -> {
            task.setGroup(GROUP);
            task.setDescription("Checks quench.mod.json and the Mixin configs, and writes the quench.mod.json that goes in the mod, with every entrypoint listed.");
            task.getModJson().from(processedResources.getAsFileTree().matching(files -> files.include(ProcessModMetadataTask.FILE)));
            // Mixin configs can be named anything, but never live among the assets and data
            task.getConfigFiles().from(processedResources.getAsFileTree().matching(files -> {
                files.include("**/*.json");
                files.exclude(ProcessModMetadataTask.FILE, "assets/**", "data/**");
            }));
            task.getResourcesDirectory().fileProvider(processResources.map(ProcessResources::getDestinationDir));
            task.getClassesDirs().from(main.getOutput().getClassesDirs());
            task.getCompileClasspath().from(main.getCompileClasspath());
            task.getQuenchClasspath().from(quenchClasspath, jarOf(com.google.gson.Gson.class));
            task.getGenerateEntrypoints().set(tongs.getGenerateEntrypoints());
            task.getSourceName().set(project.getName());
            task.getJavaLauncher().convention(toolchains.launcherFor(java.getToolchain()));
            task.getOutputDirectory().set(modMetadataDir);
        });
        // The checked quench.mod.json takes the place of the one in the resources, in the jar and in dev runs
        main.getOutput().dir(Map.of("builtBy", processModMetadata), modMetadataDir);
        project.getTasks().named(JavaPlugin.JAR_TASK_NAME, Jar.class, jar -> jar.exclude(element -> {
            if (!element.getPath().equals(ProcessModMetadataTask.FILE)) {
                return false;
            }
            File checked = modMetadataDir.get().file(ProcessModMetadataTask.FILE).getAsFile();
            return checked.isFile() && !element.getFile().equals(checked);
        }));

        // With Quench, the project's own output is the mod being developed. The checked
        // quench.mod.json comes first, since Quench reads the first one it finds
        Provider<Object> devMod = project.provider(() -> quench.get().getDependencies().isEmpty() ? List.of() : List.of(modMetadataDir, main.getOutput()));
        // Each run task has a launch-spec twin configured the same way, which writes the command
        // instead of running it, so benchmarks and IDE run configs launch exactly what Tongs does
        Action<RunClientTask> configureClient = task -> {
            task.setGroup(GROUP);
            task.dependsOn(downloadAssets);
            task.classpath(main.getRuntimeClasspath());
            task.getMainClass().convention(meta.map(m ->
                    quench.get().getDependencies().isEmpty() ? m.mainClass() : QUENCH_CLIENT_MAIN));
            task.getVersionJson().fileProvider(version.map(v -> minecraft.versionJson(v).toFile()));
            task.getAssetsDirectory().set(minecraft.assetsDirectory().toFile());
            task.getNativesDirectory().set(project.getLayout().getBuildDirectory().dir("tongs/natives"));
            task.getUsername().set(tongs.getUsername());
            task.getLauncherVersion().set(pluginVersion());
            task.getDevModPaths().from(devMod);
            task.setWorkingDir(tongs.getRunDirectory());
        };
        Action<RunServerTask> configureServer = task -> {
            task.setGroup(GROUP);
            task.classpath(main.getOutput(), serverRuntime);
            task.getMainClass().convention(version.map(v ->
                    quench.get().getDependencies().isEmpty() ? minecraft.server(v).mainClass() : QUENCH_SERVER_MAIN));
            // The server ships no launch arguments, so borrow the two JVM flags the client's version
            // JSON passes; without them Java 25 warns about JNA's native access and Netty's Unsafe use
            task.jvmArgs("--enable-native-access=ALL-UNNAMED", "--sun-misc-unsafe-memory-access=allow");
            task.args("nogui");
            task.getDevModPaths().from(devMod);
            task.setWorkingDir(tongs.getServerRunDirectory());
        };

        project.getTasks().register("runClient", RunClientTask.class, task -> {
            configureClient.execute(task);
            task.setDescription("Runs the Minecraft client with this project on the classpath, through Quench if it's a dependency.");
        });
        project.getTasks().register("clientLaunchSpec", RunClientTask.class, task -> {
            configureClient.execute(task);
            task.setDescription("Writes the command runClient would run to build/tongs/launch/client.json.");
            task.getLaunchSpecFile().set(project.getLayout().getBuildDirectory().file("tongs/launch/client.json"));
        });
        project.getTasks().register("runServer", RunServerTask.class, task -> {
            configureServer.execute(task);
            task.setDescription("Runs the dedicated Minecraft server with this project on the classpath, through Quench if it's a dependency.");
            // Lets the server console take commands such as "stop"
            task.setStandardInput(System.in);
        });
        project.getTasks().register("serverLaunchSpec", RunServerTask.class, task -> {
            configureServer.execute(task);
            task.setDescription("Writes the command runServer would run to build/tongs/launch/server.json.");
            task.getLaunchSpecFile().set(project.getLayout().getBuildDirectory().file("tongs/launch/server.json"));
        });
    }

    private static void javaRuntime(AttributeContainer attributes, ObjectFactory objects) {
        attributes.attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.class, Usage.JAVA_RUNTIME));
        attributes.attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.class, Category.LIBRARY));
        attributes.attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.class, LibraryElements.JAR));
        attributes.attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.class, Bundling.EXTERNAL));
        attributes.attribute(TargetJvmEnvironment.TARGET_JVM_ENVIRONMENT_ATTRIBUTE,
                objects.named(TargetJvmEnvironment.class, TargetJvmEnvironment.STANDARD_JVM));
    }

    /** The jar or folder a class of Tongs' own classpath was loaded from. */
    private static File jarOf(Class<?> type) {
        try {
            return new File(type.getProtectionDomain().getCodeSource().getLocation().toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("Can't locate " + type.getName(), e);
        }
    }

    private static List<Dependency> dependencies(DependencyFactory factory, List<String> notations) {
        List<Dependency> dependencies = new ArrayList<>();
        for (String notation : notations) {
            ExternalModuleDependency dependency = factory.create(notation);
            // The version JSON and server bundle already list every library, so pulling in POM
            // dependencies from another repository would only add jars the game doesn't ship with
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
