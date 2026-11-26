package sh.pustka.tongs.worker;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.classfile.Annotation;
import java.lang.classfile.AnnotationElement;
import java.lang.classfile.AnnotationValue;
import java.lang.classfile.AttributedElement;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.lang.classfile.constantpool.StringEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.lang.reflect.AccessFlag;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Classes read from class files with the Class-File API: the mod's own, all read up front from its
 * classes folders, and any other from the compile classpath, read when first asked for. Only what
 * Tongs' checks need is kept.
 */
final class ClassIndex implements AutoCloseable {

    /**
     * A class, by its internal name, such as {@code com/example/ExampleMod}.
     *
     * @param minecraftClass the first of Minecraft's or Mojang's classes it refers to, with dots, such
     *                       as {@code net.minecraft.world.level.block.Block}, or null if it uses none
     */
    record ClassInfo(String name, int flags, String superName, List<String> interfaces, List<MethodInfo> methods,
                     List<AnnotationInfo> annotations, String minecraftClass) {

        boolean is(AccessFlag flag) {
            return (flags & flag.mask()) != 0;
        }

        /** The annotation with this descriptor, such as {@code Lorg/spongepowered/asm/mixin/Mixin;}, or null. */
        AnnotationInfo annotation(String descriptor) {
            return ClassIndex.annotation(annotations, descriptor);
        }

        /** The class's name as Java writes it, with dots, keeping {@code $} for nested classes. */
        String binaryName() {
            return name.replace('/', '.');
        }
    }

    record MethodInfo(String name, String descriptor, int flags, List<AnnotationInfo> annotations) {

        boolean is(AccessFlag flag) {
            return (flags & flag.mask()) != 0;
        }
    }

    /**
     * An annotation and its values: strings, boxed numbers and booleans, {@link ClassValue}s,
     * {@link EnumValue}s, nested annotations and lists of these.
     */
    record AnnotationInfo(String descriptor, Map<String, Object> values) {

        /** The value's strings, whether it was written as one string or a list. */
        List<String> strings(String name) {
            Object value = values.get(name);
            List<String> strings = new ArrayList<>();
            for (Object element : value instanceof List<?> list ? list : value == null ? List.of() : List.of(value)) {
                if (element instanceof String string) {
                    strings.add(string);
                }
            }
            return strings;
        }

        /** The value's classes, as internal names, whether written as one class or a list. */
        List<String> classes(String name) {
            Object value = values.get(name);
            List<String> classes = new ArrayList<>();
            for (Object element : value instanceof List<?> list ? list : value == null ? List.of() : List.of(value)) {
                if (element instanceof ClassValue type && type.descriptor().startsWith("L") && type.descriptor().endsWith(";")) {
                    classes.add(type.descriptor().substring(1, type.descriptor().length() - 1));
                }
            }
            return classes;
        }
    }

    /** A class written in an annotation, as its descriptor, such as {@code Lnet/minecraft/client/Minecraft;}. */
    record ClassValue(String descriptor) {
    }

    record EnumValue(String descriptor, String name) {
    }

    private final Map<String, ClassInfo> own = new TreeMap<>();
    private final List<Path> classpath;
    private final Map<Path, ZipFile> jars = new HashMap<>();
    private final Map<String, Optional<ClassInfo>> others = new HashMap<>();

    /**
     * @param classesDirs the mod's own classes folders
     * @param classpath   jars and folders the mod compiles against, for the classes it uses
     */
    ClassIndex(List<Path> classesDirs, List<Path> classpath) throws IOException {
        for (Path dir : classesDirs) {
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (Stream<Path> files = Files.walk(dir)) {
                for (Path file : files.filter(f -> f.getFileName().toString().endsWith(".class")).sorted().toList()) {
                    String fileName = file.getFileName().toString();
                    if (fileName.equals("module-info.class") || fileName.equals("package-info.class")) {
                        continue;
                    }
                    ClassInfo info = read(Files.readAllBytes(file));
                    own.putIfAbsent(info.name(), info);
                }
            }
        }
        this.classpath = List.copyOf(classpath);
    }

    /** The mod's own classes, sorted by name. */
    Collection<ClassInfo> own() {
        return own.values();
    }

    boolean isOwn(String name) {
        return own.containsKey(name);
    }

    /** The class with this internal name, from the mod or its classpath, or null if neither has it. */
    ClassInfo find(String name) {
        ClassInfo info = own.get(name);
        if (info != null) {
            return info;
        }
        return others.computeIfAbsent(name, this::load).orElse(null);
    }

    /**
     * Whether the class is {@code type} or extends or implements it, as far as the mod and its
     * classpath show. The JDK's own classes aren't on the classpath, so they count as implementing
     * nothing.
     */
    boolean isSubtype(String name, String type) {
        Deque<String> queue = new ArrayDeque<>(List.of(name));
        Set<String> seen = new HashSet<>();
        while (!queue.isEmpty()) {
            String current = queue.removeFirst();
            if (!seen.add(current)) {
                continue;
            }
            if (current.equals(type)) {
                return true;
            }
            ClassInfo info = find(current);
            if (info == null) {
                continue;
            }
            if (info.superName() != null) {
                queue.add(info.superName());
            }
            queue.addAll(info.interfaces());
        }
        return false;
    }

    private Optional<ClassInfo> load(String name) {
        String path = name + ".class";
        try {
            for (Path entry : classpath) {
                if (Files.isDirectory(entry)) {
                    Path file = entry.resolve(path);
                    if (Files.isRegularFile(file)) {
                        return Optional.of(read(Files.readAllBytes(file)));
                    }
                } else if (Files.isRegularFile(entry)) {
                    ZipFile zip = jars.get(entry);
                    if (zip == null) {
                        zip = new ZipFile(entry.toFile());
                        jars.put(entry, zip);
                    }
                    ZipEntry zipEntry = zip.getEntry(path);
                    if (zipEntry != null) {
                        try (InputStream in = zip.getInputStream(zipEntry)) {
                            return Optional.of(read(in.readAllBytes()));
                        }
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Couldn't read " + path + " from the classpath", e);
        }
        return Optional.empty();
    }

    static ClassInfo read(byte[] bytes) {
        ClassModel model = ClassFile.of().parse(bytes);
        List<MethodInfo> methods = new ArrayList<>();
        for (MethodModel method : model.methods()) {
            methods.add(new MethodInfo(method.methodName().stringValue(), method.methodType().stringValue(),
                    method.flags().flagsMask(), annotations(method)));
        }
        return new ClassInfo(model.thisClass().asInternalName(), model.flags().flagsMask(),
                model.superclass().map(ClassEntry::asInternalName).orElse(null),
                model.interfaces().stream().map(ClassEntry::asInternalName).toList(),
                List.copyOf(methods), annotations(model), minecraftClass(model));
    }

    /**
     * The first of Minecraft's or Mojang's classes the class file names anywhere: as a class it uses,
     * or in a descriptor, signature or annotation. String constants don't count, since a string
     * that happens to look like a class name doesn't use the class.
     */
    private static String minecraftClass(ClassModel model) {
        Set<Utf8Entry> literals = new HashSet<>();
        for (PoolEntry entry : model.constantPool()) {
            if (entry instanceof StringEntry string) {
                literals.add(string.utf8());
            }
        }
        for (PoolEntry entry : model.constantPool()) {
            if (entry instanceof Utf8Entry utf8 && !literals.contains(utf8)) {
                String text = utf8.stringValue();
                for (String prefix : List.of("net/minecraft/", "com/mojang/")) {
                    int start = text.indexOf(prefix);
                    if (start >= 0) {
                        int end = start;
                        while (end < text.length() && ";<>()[".indexOf(text.charAt(end)) < 0) {
                            end++;
                        }
                        return text.substring(start, end).replace('/', '.');
                    }
                }
            }
        }
        return null;
    }

    /** Both visible and invisible annotations: Mixin's own are invisible, kept only in the class file. */
    private static List<AnnotationInfo> annotations(AttributedElement element) {
        List<AnnotationInfo> annotations = new ArrayList<>();
        element.findAttribute(Attributes.runtimeVisibleAnnotations())
                .ifPresent(attribute -> attribute.annotations().forEach(a -> annotations.add(annotation(a))));
        element.findAttribute(Attributes.runtimeInvisibleAnnotations())
                .ifPresent(attribute -> attribute.annotations().forEach(a -> annotations.add(annotation(a))));
        return List.copyOf(annotations);
    }

    private static AnnotationInfo annotation(Annotation annotation) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (AnnotationElement element : annotation.elements()) {
            values.put(element.name().stringValue(), value(element.value()));
        }
        return new AnnotationInfo(annotation.className().stringValue(), values);
    }

    private static Object value(AnnotationValue value) {
        return switch (value) {
            case AnnotationValue.OfConstant constant -> constant.resolvedValue();
            case AnnotationValue.OfClass type -> new ClassValue(type.className().stringValue());
            case AnnotationValue.OfEnum constant -> new EnumValue(constant.className().stringValue(), constant.constantName().stringValue());
            case AnnotationValue.OfAnnotation nested -> annotation(nested.annotation());
            case AnnotationValue.OfArray array -> array.values().stream().map(ClassIndex::value).toList();
        };
    }

    static AnnotationInfo annotation(List<AnnotationInfo> annotations, String descriptor) {
        for (AnnotationInfo annotation : annotations) {
            if (annotation.descriptor().equals(descriptor)) {
                return annotation;
            }
        }
        return null;
    }

    @Override
    public void close() throws IOException {
        for (ZipFile zip : jars.values()) {
            zip.close();
        }
    }
}
