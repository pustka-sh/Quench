package sh.pustka.quench.launch;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.FieldModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.instrument.ClassDefinition;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.instrument.UnmodifiableClassException;
import java.lang.management.ManagementFactory;
import java.lang.reflect.InvocationTargetException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.ProtectionDomain;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.management.HotSpotDiagnosticMXBean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import sh.pustka.quench.launch.GameClassLoader.DevClassChange;
import sh.pustka.quench.launch.mixin.MixinSupport;
import sh.pustka.quench.launch.mod.ModLoadingException;
import sh.pustka.quench.launch.mod.ModMetadata;

/**
 * Hot reload, in development only: swaps a rebuilt mod into the running game. Tongs' dev runs
 * start the game with Quench as a Java agent and {@code -Dquench.hotReload=true}; then its
 * {@code reload} task asks the game, over a socket on this machine, to look at what changed:
 * <ul>
 *   <li>Classes are redefined with the JVM's class redefinition, through the same patches and
 *       Mixins they were defined with. A plain JVM only swaps method bodies; JetBrains Runtime
 *       with {@code -XX:+AllowEnhancedClassRedefinition} also takes new fields, methods and lambdas.</li>
 *   <li>A changed Mixin is read by Mixin again, then applied anew to the classes it targets.</li>
 *   <li>Changed assets reload the client's resources, as F3+T does; changed data reloads the
 *       server's data packs, as {@code /reload} does.</li>
 * </ul>
 * An IDE debugger's own HotSwap goes through Quench too, so Mixins still apply to what it swaps.
 * Normal play never starts any of this.
 */
final class HotReload {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");
    /** Where a running game says how to reach it, inside its game directory. */
    static final String STATE_FILE = ".quench/dev/hot-reload.json";
    private static final String MIXIN = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final String DEV_RELOADS = "sh.pustka.quench.impl.dev.DevReloads";
    private static final String CLIENT_DEV_RELOADS = "sh.pustka.quench.impl.client.ClientDevReloads";
    private static volatile Instrumentation instrumentation;
    /** Set while Quench redefines classes itself, so its watch on the debugger's swaps leaves those alone. */
    private static final ThreadLocal<Boolean> REDEFINING = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private final GameClassLoader loader;
    private final Instrumentation inst;
    private final String side;
    private final List<Path> devFolders;
    private final Set<String> metadataFiles;
    private final boolean enhanced;
    /** Every file in the dev folders but classes, with a hash of its contents. */
    private Map<String, String> resources;
    /** The mod's quench.mod.json as the game uses it: as it started, or with the listeners rebound since. */
    private JsonObject metadata;

    HotReload(GameClassLoader loader, Instrumentation inst, String side, List<Path> devFolders, Set<String> metadataFiles) {
        this.loader = loader;
        this.inst = inst;
        this.side = side;
        this.devFolders = devFolders;
        this.metadataFiles = metadataFiles;
        this.enhanced = enhancedRedefinition();
        this.resources = resources();
        this.metadata = readMetadata();
    }

    /** The dev mod's quench.mod.json, from the first dev folder that has one, as discovery reads it; null if none can be read. */
    private JsonObject readMetadata() {
        for (Path folder : devFolders) {
            Path file = folder.resolve(ModMetadata.FILE);
            if (Files.isRegularFile(file)) {
                try {
                    return JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                } catch (IOException | RuntimeException e) {
                    LOGGER.warn("Hot reload couldn't read {}", file, e);
                    return null;
                }
            }
        }
        return null;
    }

    /**
     * When quench.mod.json changed only in its listeners, as Tongs' index does when a listener is
     * added, removed or changes its event or priority, the game binds them again. Anything else in
     * it is read only as the game starts.
     *
     * @return whether the change was only to the listeners, now bound again
     */
    private boolean rebindListeners() {
        JsonObject now = readMetadata();
        if (metadata == null || now == null) {
            return false;
        }
        JsonObject before = metadata.deepCopy();
        JsonObject after = now.deepCopy();
        before.remove("listeners");
        after.remove("listeners");
        if (!before.equals(after)) {
            return false;
        }
        ModMetadata parsed;
        try {
            parsed = ModMetadata.parse(now.toString(), ModMetadata.FILE);
        } catch (ModLoadingException e) {
            return false;
        }
        List<Map<String, Object>> listeners = new ArrayList<>();
        for (ModMetadata.Listener listener : parsed.listeners()) {
            listeners.add(Map.of("method", listener.method(), "event", listener.event(), "priority", listener.priority(),
                    "receiveCancelled", listener.receiveCancelled()));
        }
        if (!callGame(DEV_RELOADS, "rebindListeners", parsed.id(), listeners)) {
            return false;
        }
        metadata = now;
        return true;
    }

    /** From {@link DevAgent}, before the game starts. */
    static void agent(Instrumentation inst) {
        instrumentation = inst;
    }

    /** The JVM's class redefinition, if Quench started as a Java agent; otherwise null. */
    static Instrumentation instrumentation() {
        return instrumentation;
    }

    /**
     * Starts hot reload if this is a dev run with it on.
     *
     * @param metadataFiles quench.mod.json and the mod's Mixin configs: read only as the game starts
     */
    static void start(GameClassLoader loader, Path gameDirectory, String side, List<Path> devFolders, Set<String> metadataFiles) {
        Instrumentation inst = instrumentation;
        if (inst == null) {
            LOGGER.warn("Hot reload is on, but Quench isn't running as a Java agent, so it can't swap classes. Tongs' dev runs start it as one");
            return;
        }
        if (devFolders.isEmpty()) {
            LOGGER.warn("Hot reload is on, but there's no mod being developed to reload");
            return;
        }
        HotReload reload = new HotReload(loader, inst, side, devFolders, metadataFiles);
        inst.addTransformer(reload.new DebuggerSwaps(), false);
        try {
            reload.listen(gameDirectory.resolve(STATE_FILE));
        } catch (IOException e) {
            LOGGER.warn("Hot reload couldn't start listening for Tongs", e);
            return;
        }
        LOGGER.info("Hot reload is on: run Tongs' reload task after changing the mod{}", reload.enhanced
                ? ". Enhanced class redefinition is on, so new fields, methods and lambdas swap in too"
                : ". This JVM only swaps method bodies; JetBrains Runtime with -XX:+AllowEnhancedClassRedefinition takes more");
    }

    /** Swaps in whatever changed in the dev folders since the game started, or since the last reload. */
    synchronized JsonObject reload() {
        long start = System.nanoTime();
        JsonObject report = new JsonObject();
        report.addProperty("side", side);
        JsonArray swapped = new JsonArray();
        JsonObject reapplied = new JsonObject();
        JsonArray problems = new JsonArray();
        JsonArray notes = new JsonArray();

        loader.rescanDevClasses();
        List<DevClassChange> changes = loader.changedDevClasses();
        Map<Class<?>, byte[]> definitions = new LinkedHashMap<>();
        List<DevClassChange> handled = new ArrayList<>();
        // Mixins first: Mixin reads each one again, then its targets are made anew with it
        for (DevClassChange change : changes) {
            if (!isMixin(change.current())) {
                continue;
            }
            List<String> targets;
            try {
                targets = MixinSupport.reload(change.name(), change.current());
            } catch (RuntimeException | LinkageError e) {
                problems.add(change.name() + ": Mixin couldn't reload it: " + e.getMessage());
                continue;
            }
            JsonArray applied = new JsonArray();
            for (String target : targets) {
                String targetName = target.replace('/', '.');
                Class<?> loaded = loader.loadedClass(targetName);
                if (loaded == null) {
                    continue; // gets the new version when it loads
                }
                try {
                    definitions.put(loaded, loader.afterMixin(targetName, loader.beforeMixin(targetName)));
                    applied.add(targetName);
                } catch (ClassNotFoundException | RuntimeException e) {
                    problems.add(change.name() + ": couldn't apply it to " + targetName + " again: " + e);
                }
            }
            reapplied.add(change.name(), applied);
            handled.add(change);
        }
        // Then the classes themselves; one never loaded, such as a class only Mixin reads, just gets noted
        for (DevClassChange change : changes) {
            if (isMixin(change.current())) {
                continue;
            }
            Class<?> loaded = loader.loadedClass(change.name());
            if (loaded != null) {
                definitions.put(loaded, loader.definitionBytes(change.name(), change.current()));
            }
            handled.add(change);
        }

        if (!definitions.isEmpty()) {
            try {
                redefine(definitions);
                definitions.keySet().forEach(type -> swapped.add(type.getName()));
            } catch (UnsupportedOperationException | LinkageError | UnmodifiableClassException | ClassNotFoundException e) {
                // The JVM swaps all of them or none, so none changed
                problems.add("Nothing was swapped: " + e.getMessage());
                for (DevClassChange change : handled) {
                    for (String structural : structuralChanges(change.previous(), change.current())) {
                        problems.add(change.name() + " " + structural);
                    }
                }
                if (!enhanced) {
                    notes.add("This JVM only swaps method bodies. Changes like these need JetBrains Runtime with "
                            + "-XX:+AllowEnhancedClassRedefinition, which Tongs sets up with enhancedHotReload, or a restart");
                }
                handled.clear();
            }
        }
        for (DevClassChange change : handled) {
            loader.redefinedDevClass(change.name(), change.current());
        }
        for (String removed : loader.removedDevClasses()) {
            notes.add(removed + " was deleted, but a loaded class stays until the game restarts");
        }

        Map<String, String> now = resources();
        Set<String> changedFiles = new TreeSet<>();
        for (String file : now.keySet()) {
            if (!now.get(file).equals(resources.get(file))) {
                changedFiles.add(file);
            }
        }
        for (String file : resources.keySet()) {
            if (!now.containsKey(file)) {
                changedFiles.add(file);
            }
        }
        resources = now;
        boolean assets = changedFiles.stream().anyMatch(file -> file.startsWith("assets/"));
        boolean data = changedFiles.stream().anyMatch(file -> file.startsWith("data/"));
        for (String file : changedFiles) {
            if (file.equals(ModMetadata.FILE) && rebindListeners()) {
                notes.add("The mod's event listeners changed, so they're bound again");
            } else if (metadataFiles.contains(file)) {
                notes.add(file + " changed; the game reads it only as it starts, so restart to use it");
            }
        }
        if (assets) {
            report.addProperty("assets", side.equals("client") && callGame(CLIENT_DEV_RELOADS, "reloadAssets"));
        }
        if (data) {
            report.addProperty("data", callGame(DEV_RELOADS, "reloadData"));
        }
        if (!swapped.isEmpty()) {
            // Where Quench will bind changed event listeners and redo registrations again, once it has them
            List<String> names = new ArrayList<>();
            swapped.forEach(name -> names.add(name.getAsString()));
            callGame(DEV_RELOADS, "afterSwap", names);
        }

        report.add("swapped", swapped);
        report.add("reapplied", reapplied);
        report.add("problems", problems);
        report.add("notes", notes);
        report.addProperty("enhanced", enhanced);
        report.addProperty("millis", (System.nanoTime() - start) / 1_000_000);
        LOGGER.info("Hot reload: swapped {} {}{}{}{}", swapped.size(), swapped.size() == 1 ? "class" : "classes",
                reapplied.isEmpty() ? "" : ", applied " + reapplied.size() + " changed " + (reapplied.size() == 1 ? "Mixin" : "Mixins") + " again",
                assets ? ", reloading assets" : "", data ? ", reloading data" : "");
        problems.forEach(problem -> LOGGER.warn("Hot reload: {}", problem.getAsString()));
        return report;
    }

    private void redefine(Map<Class<?>, byte[]> definitions) throws UnmodifiableClassException, ClassNotFoundException {
        ClassDefinition[] all = definitions.entrySet().stream()
                .map(entry -> new ClassDefinition(entry.getKey(), entry.getValue())).toArray(ClassDefinition[]::new);
        REDEFINING.set(true);
        try {
            inst.redefineClasses(all);
        } finally {
            REDEFINING.set(false);
        }
    }

    /** Calls a static method of Quench's game side, which lives in the game's class loader. False if it couldn't. */
    private boolean callGame(String className, String method, Object... arguments) {
        try {
            Class<?>[] types = new Class<?>[arguments.length];
            for (int i = 0; i < arguments.length; i++) {
                types[i] = arguments[i] instanceof List<?> ? List.class : arguments[i].getClass();
            }
            Object result = loader.loadClass(className).getMethod(method, types).invoke(null, arguments);
            return !(result instanceof Boolean answer) || answer;
        } catch (InvocationTargetException e) {
            LOGGER.warn("Hot reload: {}.{} failed", className, method, e.getCause());
            return false;
        } catch (ReflectiveOperationException | LinkageError e) {
            LOGGER.warn("Hot reload: couldn't call {}.{}", className, method, e);
            return false;
        }
    }

    private static boolean isMixin(byte[] bytes) {
        try {
            return ClassFile.of().parse(bytes).findAttribute(Attributes.runtimeInvisibleAnnotations())
                    .map(attribute -> attribute.annotations().stream().anyMatch(a -> a.className().equalsString(MIXIN)))
                    .orElse(false);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * How a class's shape changed between two versions, in the terms a plain JVM's class
     * redefinition refuses: methods or fields added or removed, or another superclass or interfaces.
     */
    static List<String> structuralChanges(byte[] previous, byte[] current) {
        List<String> changes = new ArrayList<>();
        ClassModel before;
        ClassModel after;
        try {
            before = ClassFile.of().parse(previous);
            after = ClassFile.of().parse(current);
        } catch (IllegalArgumentException e) {
            return changes;
        }
        if (!before.superclass().map(ClassEntry::asInternalName).equals(after.superclass().map(ClassEntry::asInternalName))) {
            changes.add("changes its superclass");
        }
        if (!before.interfaces().stream().map(ClassEntry::asInternalName).toList()
                .equals(after.interfaces().stream().map(ClassEntry::asInternalName).toList())) {
            changes.add("changes the interfaces it implements");
        }
        Set<String> methodsBefore = methods(before);
        Set<String> methodsAfter = methods(after);
        for (String method : methodsAfter) {
            if (!methodsBefore.contains(method)) {
                changes.add("adds the method " + method + (method.startsWith("lambda$") ? ", a lambda's body" : ""));
            }
        }
        for (String method : methodsBefore) {
            if (!methodsAfter.contains(method)) {
                changes.add("removes the method " + method);
            }
        }
        Set<String> fieldsBefore = fields(before);
        Set<String> fieldsAfter = fields(after);
        for (String field : fieldsAfter) {
            if (!fieldsBefore.contains(field)) {
                changes.add("adds the field " + field);
            }
        }
        for (String field : fieldsBefore) {
            if (!fieldsAfter.contains(field)) {
                changes.add("removes the field " + field);
            }
        }
        return changes;
    }

    private static Set<String> methods(ClassModel model) {
        Set<String> methods = new TreeSet<>();
        for (MethodModel method : model.methods()) {
            methods.add(method.methodName().stringValue() + method.methodType().stringValue());
        }
        return methods;
    }

    private static Set<String> fields(ClassModel model) {
        Set<String> fields = new TreeSet<>();
        for (FieldModel field : model.fields()) {
            fields.add(field.fieldName().stringValue() + ":" + field.fieldType().stringValue());
        }
        return fields;
    }

    /** Every file in the dev folders except classes, by path within its folder, with a hash of its contents. */
    private Map<String, String> resources() {
        Map<String, String> files = new TreeMap<>();
        for (Path folder : devFolders) {
            if (!Files.isDirectory(folder)) {
                continue;
            }
            try (Stream<Path> walk = Files.walk(folder)) {
                for (Path file : walk.filter(Files::isRegularFile).toList()) {
                    String relative = folder.relativize(file).toString().replace(File.separatorChar, '/');
                    if (!relative.endsWith(".class") && !files.containsKey(relative)) {
                        files.put(relative, hash(Files.readAllBytes(file)));
                    }
                }
            } catch (IOException e) {
                LOGGER.warn("Hot reload couldn't read {}", folder, e);
            }
        }
        return files;
    }

    private static String hash(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Whether the JVM takes new fields, methods and classes in a redefinition, as JetBrains Runtime can. */
    private static boolean enhancedRedefinition() {
        try {
            HotSpotDiagnosticMXBean diagnostics = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
            return Boolean.parseBoolean(diagnostics.getVMOption("AllowEnhancedClassRedefinition").getValue());
        } catch (IllegalArgumentException | LinkageError | SecurityException e) {
            return false;
        }
    }

    /**
     * Listens on this machine for Tongs' reload task, and writes where to the game directory: a
     * port, and a token each request has to bring, so nothing else that finds the port can reload.
     */
    private void listen(Path stateFile) throws IOException {
        ServerSocket server = new ServerSocket(0, 8, InetAddress.getLoopbackAddress());
        byte[] secret = new byte[16];
        new SecureRandom().nextBytes(secret);
        String token = HexFormat.of().formatHex(secret);
        JsonObject state = new JsonObject();
        state.addProperty("port", server.getLocalPort());
        state.addProperty("token", token);
        state.addProperty("pid", ProcessHandle.current().pid());
        state.addProperty("side", side);
        String json = state.toString();
        Files.createDirectories(stateFile.getParent());
        Path temp = Files.createTempFile(stateFile.getParent(), "hot-reload", ".tmp");
        Files.writeString(temp, json);
        Files.move(temp, stateFile, StandardCopyOption.REPLACE_EXISTING);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                if (Files.isRegularFile(stateFile) && Files.readString(stateFile).equals(json)) {
                    Files.delete(stateFile);
                }
            } catch (IOException e) {
                // A stale file only means Tongs finds nobody listening
            }
        }, "Quench hot reload cleanup"));

        Thread.ofPlatform().daemon().name("Quench hot reload").start(() -> {
            while (!server.isClosed()) {
                try (Socket socket = server.accept()) {
                    socket.setSoTimeout(10_000);
                    BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                    Writer out = new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8);
                    JsonObject request = JsonParser.parseString(in.readLine()).getAsJsonObject();
                    JsonObject response;
                    if (!request.has("token") || !request.get("token").getAsString().equals(token)) {
                        response = new JsonObject();
                        response.addProperty("error", "wrong token");
                    } else {
                        response = reload();
                    }
                    out.write(response + "\n");
                    out.flush();
                } catch (IOException | RuntimeException e) {
                    LOGGER.warn("Hot reload: a request from Tongs failed", e);
                }
            }
        });
    }

    /**
     * Sees classes a debugger swaps in, such as IntelliJ's HotSwap. The debugger's bytes come
     * straight from the compiler, so Quench's patches and Mixins are applied to them as when the
     * class was defined, and Quench notes the swap.
     */
    private final class DebuggerSwaps implements ClassFileTransformer {
        @Override
        public byte[] transform(Module module, ClassLoader classLoader, String className, Class<?> redefined, ProtectionDomain domain,
                                byte[] bytes) {
            if (redefined == null || classLoader != loader || className == null || REDEFINING.get()) {
                return null;
            }
            String name = className.replace('/', '.');
            if (!loader.isDevClass(name)) {
                return null;
            }
            try {
                byte[] processed = loader.definitionBytes(name, bytes);
                loader.redefinedDevClass(name, bytes);
                LOGGER.info("Hot reload: the debugger swapped in {}", name);
                return processed == bytes ? null : processed;
            } catch (RuntimeException | LinkageError e) {
                LOGGER.warn("Hot reload: couldn't apply Quench's patches and Mixins to {} as the debugger swapped it in", name, e);
                return null;
            }
        }
    }
}
