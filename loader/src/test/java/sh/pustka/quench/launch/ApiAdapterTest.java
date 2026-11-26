package sh.pustka.quench.launch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.lang.reflect.AccessFlag;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * The version adapter's guarantees: the API names nothing of Minecraft's, Minecraft's classes
 * implement it, and no vanilla method silently takes the place of an API method.
 */
class ApiAdapterTest {
    private static final String API = "sh/pustka/quench/api/";

    /** Mods that use only the API must not reach Minecraft's classes through it, or they'd be tied to this version. */
    @Test
    void theApiNamesNoMinecraftClasses() throws IOException {
        Path classes = Path.of(URI(ApiInjections.class)).resolve(API);
        List<String> problems = new ArrayList<>();
        try (Stream<Path> files = Files.walk(classes)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".class")).toList()) {
                ClassModel model = ClassFile.of().parse(Files.readAllBytes(file));
                for (PoolEntry entry : model.constantPool()) {
                    String text = entry instanceof ClassEntry type ? type.asInternalName() : entry instanceof Utf8Entry utf8 ? utf8.stringValue() : null;
                    if (text != null && (text.contains("net/minecraft/") || text.contains("com/mojang/"))) {
                        problems.add(model.thisClass().asInternalName() + " mentions " + text);
                    }
                }
            }
        }
        assertEquals(List.of(), problems);
    }

    /**
     * Against the real Minecraft jar on the test classpath: an API method with the same name and
     * descriptor as one of the vanilla class's would never run, since a class's own method wins over
     * an interface's default. Any such clash must be listed as meaning the same, and listed ones
     * must still exist, so a new Minecraft version can't change either unnoticed.
     */
    @Test
    void noVanillaMethodTakesAnApiMethodsPlace() throws IOException {
        Set<String> clashes = new TreeSet<>();
        for (Map.Entry<String, String> injection : ApiInjections.INTERFACES.entrySet()) {
            Set<String> api = methods(injection.getValue().replace('.', '/'), true);
            Set<String> vanilla = methods(injection.getKey().replace('.', '/'), false);
            for (String method : api) {
                if (vanilla.contains(method)) {
                    clashes.add(injection.getKey() + " " + method);
                }
            }
        }
        Set<String> unlisted = new TreeSet<>(clashes);
        unlisted.removeAll(ApiInjections.SAME_MEANING);
        Set<String> gone = new TreeSet<>(ApiInjections.SAME_MEANING);
        gone.removeAll(clashes);
        assertEquals(Set.of(), unlisted, "vanilla methods that would run instead of the API's");
        assertEquals(Set.of(), gone, "listed clashes Minecraft no longer has");
    }

    /** Through the launch path's patches, on the fake game: Minecraft's classes come out implementing the API. */
    @Test
    void minecraftsClassesImplementTheApi() throws Exception {
        URL fakeGame = Path.of(System.getProperty("quench.test.fakeGame")).toUri().toURL();
        URL loaderClasses = Launch.class.getProtectionDomain().getCodeSource().getLocation();
        try (GameClassLoader loader = new GameClassLoader(new URL[] {fakeGame, loaderClasses}, ApiAdapterTest.class.getClassLoader(),
                GamePatches.server())) {
            for (String[] pair : new String[][] {
                    {"net.minecraft.world.level.block.state.BlockState", "sh.pustka.quench.api.block.QBlockState"},
                    {"net.minecraft.core.BlockPos", "sh.pustka.quench.api.world.QPos"},
                    {"net.minecraft.server.MinecraftServer", "sh.pustka.quench.api.server.QServer"}}) {
                Class<?> vanilla = loader.loadClass(pair[0]);
                assertTrue(loader.loadClass(pair[1]).isAssignableFrom(vanilla), pair[0] + " implements " + pair[1]);
            }
        }
    }

    /** The adapter turns directions into Minecraft's by position, so the two lists must agree. */
    @Test
    void directionsAreInMinecraftsOrder() throws IOException {
        List<String> vanilla = new ArrayList<>();
        try (InputStream in = ClassLoader.getSystemResourceAsStream("net/minecraft/core/Direction.class")) {
            for (var field : ClassFile.of().parse(in.readAllBytes()).fields()) {
                if (field.flags().has(AccessFlag.ENUM)) {
                    vanilla.add(field.fieldName().stringValue());
                }
            }
        }
        assertEquals(vanilla, Stream.of(sh.pustka.quench.api.world.QDirection.values()).map(Enum::name).toList());
    }

    /**
     * Instance methods of the class and every supertype, as {@code name+descriptor}: for the API, its
     * interfaces' own; for vanilla, the ones dispatch could pick, so not private ones.
     */
    private static Set<String> methods(String internalName, boolean apiOnly) throws IOException {
        Set<String> methods = new HashSet<>();
        Deque<String> queue = new ArrayDeque<>(List.of(internalName));
        Set<String> seen = new HashSet<>();
        while (!queue.isEmpty()) {
            String name = queue.removeFirst();
            if (!seen.add(name) || (apiOnly && !name.startsWith(API)) || name.startsWith("java/")) {
                continue;
            }
            ClassModel model;
            try (InputStream in = ClassLoader.getSystemResourceAsStream(name + ".class")) {
                if (in == null) {
                    continue;
                }
                model = ClassFile.of().parse(in.readAllBytes());
            }
            for (MethodModel method : model.methods()) {
                String methodName = method.methodName().stringValue();
                if (!method.flags().has(AccessFlag.STATIC) && !method.flags().has(AccessFlag.PRIVATE) && !methodName.startsWith("<")) {
                    methods.add(methodName + method.methodType().stringValue());
                }
            }
            model.superclass().ifPresent(superclass -> queue.add(superclass.asInternalName()));
            model.interfaces().forEach(entry -> queue.add(entry.asInternalName()));
        }
        return methods;
    }

    private static java.net.URI URI(Class<?> type) {
        try {
            return type.getProtectionDomain().getCodeSource().getLocation().toURI();
        } catch (java.net.URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }
}
