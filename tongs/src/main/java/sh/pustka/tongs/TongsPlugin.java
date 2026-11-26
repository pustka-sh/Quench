package sh.pustka.tongs;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.Callable;
import java.util.function.Supplier;
import java.util.zip.ZipFile;

import com.google.gson.JsonObject;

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
import org.gradle.api.file.RegularFile;
import org.gradle.api.logging.Logger;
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
import org.gradle.jvm.toolchain.JvmVendorSpec;
import org.gradle.language.jvm.tasks.ProcessResources;

import sh.pustka.tongs.minecraft.JetBrainsRuntime;
import sh.pustka.tongs.minecraft.MavenCoordinate;
import sh.pustka.tongs.minecraft.MinecraftProvider;
import sh.pustka.tongs.minecraft.VersionMeta;
import sh.pustka.tongs.task.DownloadAssetsTask;
import sh.pustka.tongs.task.GameRunTask;
import sh.pustka.tongs.task.GenerateIntellijRunsTask;
import sh.pustka.tongs.task.GenerateSourcesTask;
import sh.pustka.tongs.task.GenerateVsCodeRunsTask;
import sh.pustka.tongs.task.ProcessModMetadataTask;
import sh.pustka.tongs.task.ReloadTask;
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
    /** Versions of the tools Tongs resolves for a build, such as the decompiler. */
    static final Properties TOOL_VERSIONS = loadToolVersions();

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
        Provider<Boolean> matchSourceLines = tongs.getMatchSourceLines();
        NamedDomainObjectProvider<DependencyScopeConfiguration> game = configurations.dependencyScope("minecraft", c -> {
            c.setDescription("The Minecraft client jar and the libraries mods compile against.");
            c.getDependencies().addAllLater(version.map(v -> dependencies(factory, clientNotations(minecraft, v, matchSourceLines.get()))));
        });
        NamedDomainObjectProvider<DependencyScopeConfiguration> natives = configurations.dependencyScope("minecraftNatives", c -> {
            c.setDescription("Minecraft's native libraries, needed only to run the game.");
            c.getDependencies().addAllLater(version.map(v -> dependencies(factory, minecraft.libraries(v).natives())));
        });
        NamedDomainObjectProvider<DependencyScopeConfiguration> server = configurations.dependencyScope("minecraftServer", c -> {
            c.setDescription("The unpacked dedicated server jar and its libraries, needed only by runServer.");
            c.getDependencies().addAllLater(version.map(v -> dependencies(factory, serverNotations(minecraft, v, matchSourceLines.get()))));
        });
        NamedDomainObjectProvider<DependencyScopeConfiguration> decompiler = configurations.dependencyScope("tongsDecompiler", c -> {
            c.setDescription("Vineflower, which genSources decompiles Minecraft with.");
            c.getDependencies().add(factory.create("org.vineflower:vineflower:" + TOOL_VERSIONS.getProperty("vineflower")));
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
        NamedDomainObjectProvider<ResolvableConfiguration> decompilerClasspath = configurations.resolvable("tongsDecompilerClasspath", c -> {
            c.setDescription("Vineflower and its libraries, for genSources.");
            c.extendsFrom(decompiler.get());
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
        // Mods get the jars that match the sources; anything else, such as a benchmark profile, Mojang's own
        tongs.getMatchSourceLines().convention(project.provider(() -> isMod(main)));

        Provider<MinecraftProvider.SourcesFiles> sourcesFiles = version.map(minecraft::sources);
        Provider<GenerateSourcesTask.Lock> sourcesLock = project.getGradle().getSharedServices()
                .registerIfAbsent("tongsSources", GenerateSourcesTask.Lock.class, spec -> spec.getMaxParallelUsages().set(1));
        project.getTasks().register("genSources", GenerateSourcesTask.class, task -> {
            task.setGroup(GROUP);
            task.setDescription("Decompiles Minecraft so IDEs show its sources, and makes copies of its jars whose line numbers match them. "
                    + "Made once per Minecraft version.");
            task.usesService(sourcesLock);
            task.getMinecraftVersion().set(version);
            task.getStamp().set(version.map(v -> sourcesStamp(minecraft, v)));
            task.getStampFile().fileProvider(sourcesFiles.map(files -> files.stamp().toFile()));
            // Asking for the libraries downloads them, the client jar included
            task.getClientJar().fileProvider(version.map(v -> {
                minecraft.libraries(v);
                return minecraft.sources(v).clientJar().toFile();
            }));
            task.getLibraries().from(version.map(minecraft::libraryJars));
            task.getSourcesJar().fileProvider(sourcesFiles.map(files -> files.sourcesJar().toFile()));
            task.getClientSourcesJar().fileProvider(sourcesFiles.map(files -> files.clientSourcesJar().toFile()));
            task.getLineMap().fileProvider(sourcesFiles.map(files -> files.lineMap().toFile()));
            task.getLineMappedJar().fileProvider(sourcesFiles.map(files -> files.lineMappedClientJar().toFile()));
            task.getLog().fileProvider(sourcesFiles.map(files -> files.log().toFile()));
            task.getDecompilerClasspath().from(decompilerClasspath);
            task.getJavaLauncher().convention(toolchains.launcherFor(java.getToolchain()));
            task.getMaxHeapSize().convention("4g");
        });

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
            task.getMinecraftVersion().set(version);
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

        // Hot reload, for a mod in development: Quench's jar starts as a Java agent, and the game
        // runs on a JetBrains Runtime if one is to be had, so more than method bodies can swap in
        tongs.getHotReload().convention(project.provider(() -> isMod(main)));
        tongs.getEnhancedHotReload().convention(true);
        Supplier<String> agentJar = memoize(() -> agentJar(quenchClasspath.get(), project.getLogger()));
        Provider<String> hotReloadAgent = project.provider(() ->
                tongs.getHotReload().get() && !quench.get().getDependencies().isEmpty() ? agentJar.get() : null);
        Supplier<String> jetBrainsJava = memoize(() -> jetBrainsJava(tongs, meta.get().javaMajorVersion(), toolchains, project.getLogger()));
        Provider<String> hotReloadJava = project.provider(() ->
                hotReloadAgent.isPresent() && tongs.getEnhancedHotReload().get() ? jetBrainsJava.get() : null);
        Action<GameRunTask> configureHotReload = task -> {
            task.getHotReloadAgent().set(hotReloadAgent);
            task.getJavaExecutable().set(hotReloadJava);
            // Only JetBrains Runtime knows the first flag; other JVMs refuse to start with it. Its
            // enhanced redefinition works only with the Serial or G1 collector, so the client trades
            // the ZGC Mojang's arguments ask for for G1, in development only
            task.getJavaExecutableArgs().set(List.of("-XX:+AllowEnhancedClassRedefinition", "-XX:-UseZGC", "-XX:+UseG1GC"));
        };

        // Each run task has a launch-spec twin configured the same way, which writes the command
        // instead of running it, so benchmarks and IDE run configs launch exactly what Tongs does
        Action<RunClientTask> configureClient = task -> {
            configureHotReload.execute(task);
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
            configureHotReload.execute(task);
            task.getMainClass().convention(version.map(v ->
                    quench.get().getDependencies().isEmpty() ? minecraft.server(v).mainClass() : QUENCH_SERVER_MAIN));
            // The server ships no launch arguments, so borrow the two JVM flags the client's version
            // JSON passes; without them Java 25 warns about JNA's native access and Netty's Unsafe use
            task.jvmArgs("--enable-native-access=ALL-UNNAMED", "--sun-misc-unsafe-memory-access=allow");
            task.args("nogui");
            task.getDevModPaths().from(devMod);
            task.setWorkingDir(tongs.getServerRunDirectory());
        };

        // Running, or writing the command for the benchmark, builds the mod and fetches what the game needs first
        Action<RunClientTask> runnableClient = task -> {
            configureClient.execute(task);
            task.setGroup(GROUP);
            task.dependsOn(downloadAssets);
            task.classpath(main.getRuntimeClasspath());
        };
        Action<RunServerTask> runnableServer = task -> {
            configureServer.execute(task);
            task.setGroup(GROUP);
            task.classpath(main.getOutput(), serverRuntime);
        };
        project.getTasks().register("runClient", RunClientTask.class, task -> {
            runnableClient.execute(task);
            task.setDescription("Runs the Minecraft client with this project on the classpath, through Quench if it's a dependency.");
        });
        project.getTasks().register("clientLaunchSpec", RunClientTask.class, task -> {
            runnableClient.execute(task);
            task.setDescription("Writes the command runClient would run to build/tongs/launch/client.json.");
            task.getLaunchSpecFile().set(project.getLayout().getBuildDirectory().file("tongs/launch/client.json"));
        });
        project.getTasks().register("runServer", RunServerTask.class, task -> {
            runnableServer.execute(task);
            task.setDescription("Runs the dedicated Minecraft server with this project on the classpath, through Quench if it's a dependency.");
            // Lets the server console take commands such as "stop"
            task.setStandardInput(System.in);
        });
        project.getTasks().register("serverLaunchSpec", RunServerTask.class, task -> {
            runnableServer.execute(task);
            task.setDescription("Writes the command runServer would run to build/tongs/launch/server.json.");
            task.getLaunchSpecFile().set(project.getLayout().getBuildDirectory().file("tongs/launch/server.json"));
        });

        // The commands IDE run configurations are made from. These take the same classpaths as
        // plain paths, so writing them builds nothing: an IDE import never waits on, or fails at,
        // compiling the mod. The IDE builds it before each launch instead
        Provider<RegularFile> clientIdeSpec = project.getLayout().getBuildDirectory().file("tongs/ide/client.json");
        Provider<RegularFile> serverIdeSpec = project.getLayout().getBuildDirectory().file("tongs/ide/server.json");
        TaskProvider<RunClientTask> clientIdeSpecTask = project.getTasks().register("clientIdeLaunchSpec", RunClientTask.class, task -> {
            configureClient.execute(task);
            task.setDescription("Writes the client command IDE run configurations are made from, without building anything.");
            task.classpath(project.files((Callable<Object>) () -> main.getRuntimeClasspath().getFiles()));
            task.getKeepMissingPaths().set(true);
            task.getLaunchSpecFile().set(clientIdeSpec);
        });
        TaskProvider<RunServerTask> serverIdeSpecTask = project.getTasks().register("serverIdeLaunchSpec", RunServerTask.class, task -> {
            configureServer.execute(task);
            task.setDescription("Writes the server command IDE run configurations are made from, without building anything.");
            task.classpath(project.files((Callable<Object>) () -> main.getOutput().getFiles()),
                    project.files((Callable<Object>) () -> serverRuntime.get().getFiles()));
            task.getKeepMissingPaths().set(true);
            task.getLaunchSpecFile().set(serverIdeSpec);
        });
        project.getTasks().register("genIntellijRuns", GenerateIntellijRunsTask.class, task -> {
            task.setGroup(GROUP);
            task.setDescription("Writes IntelliJ IDEA run configurations for the client and server, launching through Quench like runClient and runServer.");
            task.dependsOn(clientIdeSpecTask, serverIdeSpecTask);
            task.getClientSpec().set(clientIdeSpec);
            task.getServerSpec().set(serverIdeSpec);
            task.getModule().set(intellijModule(project, main));
            task.getNamePrefix().set(project.getName());
            task.getProjectDirectory().set(project.getLayout().getProjectDirectory());
            task.getRootDirectory().set(project.getRootProject().getLayout().getProjectDirectory());
        });
        project.getTasks().register("genVsCodeRuns", GenerateVsCodeRunsTask.class, task -> {
            task.setGroup(GROUP);
            task.setDescription("Adds VS Code launch configurations for the client and server to .vscode/launch.json, launching through Quench like runClient and runServer.");
            task.dependsOn(clientIdeSpecTask, serverIdeSpecTask);
            task.getClientSpec().set(clientIdeSpec);
            task.getServerSpec().set(serverIdeSpec);
            task.getProjectPath().set(project.getPath());
            task.getProjectName().set(project.getName());
            task.getWorkspaceDirectory().set(project.getRootProject().getLayout().getProjectDirectory());
        });

        project.getTasks().register("reload", ReloadTask.class, task -> {
            task.setGroup(GROUP);
            task.setDescription("Swaps the rebuilt mod into the game it's running in, without a restart. With --continuous, "
                    + "rebuilds and swaps on every save.");
            task.dependsOn(main.getClassesTaskName());
            task.getGameDirectories().add(tongs.getRunDirectory().map(Directory::getAsFile));
            task.getGameDirectories().add(tongs.getServerRunDirectory().map(Directory::getAsFile));
        });

        if (Boolean.getBoolean("idea.sync.active")) {
            // IntelliJ is importing the project: make the sources and, for a mod, the run
            // configurations as part of the import, so both are there when it finishes. After the
            // first time, genSources only checks the sources are there
            project.afterEvaluate(evaluated -> {
                List<String> tasks = new ArrayList<>(start.getTaskNames());
                tasks.add(project.absoluteProjectPath("genSources"));
                if (isMod(main)) {
                    tasks.add(project.absoluteProjectPath("genIntellijRuns"));
                }
                start.setTaskNames(tasks);
            });
        }
    }

    /** A mod is a project whose resources have a quench.mod.json. */
    private static boolean isMod(SourceSet main) {
        return main.getResources().getSrcDirs().stream().anyMatch(dir -> new File(dir, ProcessModMetadataTask.FILE).isFile());
    }

    /** The name IntelliJ gives a source set's module when it imports a Gradle build, such as {@code quench.example-mod.main}. */
    static String intellijModule(Project project, SourceSet sourceSet) {
        String path = project == project.getRootProject() ? "" : project.getPath().replace(':', '.');
        return project.getRootProject().getName() + path + "." + sourceSet.getName();
    }

    /**
     * What the client compiles and runs against: Mojang's jar, or the copy that matches the
     * sources, once genSources has made it and if the project wants it.
     */
    private static List<String> clientNotations(MinecraftProvider minecraft, String version, boolean matchSourceLines) {
        List<String> notations = minecraft.libraries(version).compile();
        if (!matchSourceLines || !minecraft.hasSources(version, sourcesStamp(minecraft, version))) {
            return notations;
        }
        String client = new MavenCoordinate(MinecraftProvider.MINECRAFT_GROUP, MinecraftProvider.CLIENT_MODULE, version, null).notation();
        String mapped = minecraft.lineMappedClient(version);
        return notations.stream().map(notation -> notation.equals(client) ? mapped : notation).toList();
    }

    /** The same for the dedicated server, whose copy is made from the client's line map when first needed. */
    private static List<String> serverNotations(MinecraftProvider minecraft, String version, boolean matchSourceLines) {
        List<String> notations = minecraft.server(version).runtime();
        String stamp = sourcesStamp(minecraft, version);
        if (!matchSourceLines || !minecraft.hasSources(version, stamp)) {
            return notations;
        }
        String server = new MavenCoordinate(MinecraftProvider.MINECRAFT_GROUP, MinecraftProvider.SERVER_MODULE, version, null).notation();
        String mapped = minecraft.lineMappedServer(version, stamp);
        return notations.stream().map(notation -> notation.equals(server) ? mapped : notation).toList();
    }

    /** What a version's sources are made from and with; sources with another stamp are made again. */
    static String sourcesStamp(MinecraftProvider minecraft, String version) {
        JsonObject stamp = new JsonObject();
        stamp.addProperty("format", 1);
        stamp.addProperty("decompiler", "vineflower " + TOOL_VERSIONS.getProperty("vineflower"));
        stamp.addProperty("client", minecraft.meta(version).download("client").sha1());
        return stamp.toString();
    }

    private static Properties loadToolVersions() {
        Properties versions = new Properties();
        try (InputStream in = TongsPlugin.class.getResourceAsStream("versions.properties")) {
            if (in == null) {
                throw new IllegalStateException("Tongs' versions.properties is missing from its jar");
            }
            versions.load(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return versions;
    }

    private static void javaRuntime(AttributeContainer attributes, ObjectFactory objects) {
        attributes.attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.class, Usage.JAVA_RUNTIME));
        attributes.attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.class, Category.LIBRARY));
        attributes.attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.class, LibraryElements.JAR));
        attributes.attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.class, Bundling.EXTERNAL));
        attributes.attribute(TargetJvmEnvironment.TARGET_JVM_ENVIRONMENT_ATTRIBUTE,
                objects.named(TargetJvmEnvironment.class, TargetJvmEnvironment.STANDARD_JVM));
    }

    /** The jar among Quench's that holds its hot reload agent, or null if this Quench has none. */
    private static String agentJar(FileCollection quench, Logger logger) {
        for (File file : quench.getFiles()) {
            if (file.isFile() && file.getName().endsWith(".jar")) {
                try (ZipFile zip = new ZipFile(file)) {
                    if (zip.getEntry("sh/pustka/quench/launch/DevAgent.class") != null) {
                        return file.getAbsolutePath();
                    }
                } catch (IOException e) {
                    // Not a jar this can read; keep looking
                }
            }
        }
        logger.warn("Tongs: this Quench has no hot reload agent, so dev runs start without hot reload");
        return null;
    }

    /**
     * The java executable of a JetBrains Runtime of this Java version, for enhanced hot reload: the
     * one the build names, one installed on this machine, or one Gradle's toolchains provide,
     * downloading it the first time. Null, with a warning, if there's none to be had.
     */
    private static String jetBrainsJava(TongsExtension tongs, int javaVersion, JavaToolchainService toolchains, Logger logger) {
        if (tongs.getJetbrainsRuntime().isPresent()) {
            Path home = tongs.getJetbrainsRuntime().get().getAsFile().toPath();
            if (!JetBrainsRuntime.matches(home, javaVersion)) {
                logger.warn("Tongs: {} doesn't look like a JetBrains Runtime {}; using it anyway, as the build says", home, javaVersion);
            }
            return JetBrainsRuntime.executable(home).toString();
        }
        Path found = JetBrainsRuntime.find(javaVersion);
        if (found != null) {
            logger.info("Tongs: hot reload runs the game on the JetBrains Runtime in {}", found);
            return JetBrainsRuntime.executable(found).toString();
        }
        logger.lifecycle("Tongs: no JetBrains Runtime {} on this machine, so asking Gradle's toolchains for one. The first time, "
                + "that downloads about 600 MB", javaVersion);
        try {
            return toolchains.launcherFor(spec -> {
                spec.getLanguageVersion().set(JavaLanguageVersion.of(javaVersion));
                spec.getVendor().set(JvmVendorSpec.JETBRAINS);
            }).get().getExecutablePath().getAsFile().getAbsolutePath();
        } catch (RuntimeException e) {
            logger.warn("Tongs: couldn't get a JetBrains Runtime {} ({}), so hot reload swaps only method bodies. Install IntelliJ IDEA, "
                    + "set tongs { jetbrainsRuntime = ... }, or set enhancedHotReload = false to stop looking", javaVersion, e.getMessage());
            return null;
        }
    }

    /** A value worked out the first time it's asked for, then kept for the rest of the build. */
    private static <T> Supplier<T> memoize(Supplier<T> supplier) {
        return new Supplier<>() {
            private boolean done;
            private T value;

            @Override
            public synchronized T get() {
                if (!done) {
                    value = supplier.get();
                    done = true;
                }
                return value;
            }
        };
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
