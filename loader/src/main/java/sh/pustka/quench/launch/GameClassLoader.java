package sh.pustka.quench.launch;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.JarURLConnection;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.URLConnection;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSigner;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Loads Minecraft's classes (and Quench's game-side hooks) itself instead of leaving them to
 * the system class loader, so each class passes through the {@link Transformer} first.
 * Libraries, the JDK and Quench's launch code still come from the parent.
 *
 * <p>Classes are defined without signers. The client jar is signed by Mojang, and mixing
 * patched (unsigned) and original (signed) classes in one package is rejected by the JVM. So
 * jars are read without checking signatures either, and with the {@link TransformCache} warm,
 * mostly not read at all.
 */
final class GameClassLoader extends URLClassLoader implements GameAccess {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");
    private static final List<String> PARENT_ONLY = List.of(
            "java.", "javax.", "jdk.", "sun.", "com.sun.", "org.xml.", "org.w3c.", "sh.pustka.quench.launch.",
            // Mixin and ASM run in the launch class loader, and transformed classes must share them
            "org.spongepowered.", "org.objectweb.asm.");

    static {
        ClassLoader.registerAsParallelCapable();
    }

    private final Transformer transformer;
    private final TransformCache cache;
    private final boolean verifyCache;
    private final Map<String, CodeSource> codeSources = new ConcurrentHashMap<>();
    /** This loader's own jars, opened without checking signatures as they're first read. */
    private final Map<Path, JarFile> jars = new ConcurrentHashMap<>();
    private final Set<JarFile> openedJars = ConcurrentHashMap.newKeySet();
    /** The jars and folders among this loader's URLs, for telling whether a resource is in one of them. */
    private final Set<Path> ownSources;
    private volatile ClassProcessor processor;
    /**
     * The folders of the mod being developed, which change while the game runs. Their classes are
     * read from there every time and never cached, so the transform cache stays the same however
     * often the mod is rebuilt.
     */
    private final List<Path> devFolders;
    /** Each class in the dev folders, by name, with its folder; looked up again when hot reload asks. */
    private volatile Map<String, Path> devClasses;
    /**
     * The bytes each dev class was last defined from, or handed to Mixin as, for telling which
     * changed since and how. Only kept in development, for a mod's own classes.
     */
    private final Map<String, byte[]> devClassBytes = new ConcurrentHashMap<>();

    GameClassLoader(URL[] urls, ClassLoader parent, List<ClassPatch> patches) {
        this(urls, parent, patches, TransformCache.disabled(), false, List.of());
    }

    /** A loader with no mod being developed among its sources. */
    GameClassLoader(URL[] urls, ClassLoader parent, List<ClassPatch> patches, TransformCache cache, boolean verifyCache) {
        this(urls, parent, patches, cache, verifyCache, List.of());
    }

    /**
     * @param verifyCache patch every class anyway and report cached bytes that differ, for debugging the cache
     * @param devFolders  the classes and resources folders of the mod being developed, also among the URLs
     */
    GameClassLoader(URL[] urls, ClassLoader parent, List<ClassPatch> patches, TransformCache cache, boolean verifyCache, List<Path> devFolders) {
        super("quench-game", urls, parent);
        this.transformer = new Transformer(patches, this);
        this.cache = cache;
        this.verifyCache = verifyCache;
        Set<Path> own = new HashSet<>();
        for (URL url : urls) {
            Path file = fileOf(url);
            if (file != null) {
                own.add(file);
            }
        }
        this.ownSources = own;
        this.devFolders = devFolders.stream().map(path -> path.toAbsolutePath().normalize()).toList();
        this.devClasses = scanDevClasses();
    }

    /** Every class file in the dev folders, by class name. The first folder to have a class wins, as on a class path. */
    private Map<String, Path> scanDevClasses() {
        Map<String, Path> classes = new HashMap<>();
        for (Path folder : devFolders) {
            if (!Files.isDirectory(folder)) {
                continue;
            }
            try (Stream<Path> files = Files.walk(folder)) {
                files.filter(file -> file.getFileName().toString().endsWith(".class")).forEach(file -> {
                    String relative = folder.relativize(file).toString().replace(File.separatorChar, '/');
                    String name = relative.substring(0, relative.length() - ".class".length()).replace('/', '.');
                    if (!name.endsWith("module-info") && !name.endsWith("package-info")) {
                        classes.putIfAbsent(name, folder);
                    }
                });
            } catch (IOException | UncheckedIOException e) {
                LOGGER.warn("Couldn't list the classes in {}", folder, e);
            }
        }
        return Map.copyOf(classes);
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        synchronized (getClassLoadingLock(name)) {
            Class<?> loaded = findLoadedClass(name);
            if (loaded == null) {
                loaded = isParentOnly(name) ? null : defineGameClass(name);
                if (loaded == null) {
                    loaded = getParent().loadClass(name);
                }
            }
            if (resolve) {
                resolveClass(loaded);
            }
            return loaded;
        }
    }

    /**
     * The game jar is usually on the system classpath too, so the parent and this loader both
     * report its resources. Listing them twice would make Minecraft see its own assets twice.
     */
    @Override
    public Enumeration<URL> getResources(String name) throws IOException {
        // Compared as strings: URL.equals can resolve host names
        Set<String> seen = new HashSet<>();
        List<URL> urls = new ArrayList<>();
        for (Enumeration<URL> e = super.getResources(name); e.hasMoreElements(); ) {
            URL url = e.nextElement();
            if (seen.add(url.toString())) {
                urls.add(url);
            }
        }
        return Collections.enumeration(urls);
    }

    /**
     * Finds the resource as usual, the parent first, but reads one in this loader's own jars
     * through the loader's handle on that jar, without checking signatures. Minecraft reads its
     * version.json this way as it starts, and the usual way, through a jar: URL, that one read set
     * up the signature check for Minecraft's jar: about 120 ms.
     */
    @Override
    public InputStream getResourceAsStream(String name) {
        URL url = getResource(name);
        if (url == null) {
            return null;
        }
        Path own = ownJarOf(url, name);
        if (own != null) {
            try {
                JarFile jar = jar(own);
                ZipEntry entry = jar.getEntry(name);
                if (entry != null) {
                    return jar.getInputStream(entry);
                }
            } catch (IOException | UncheckedIOException e) {
                // Read it the usual way, below
            }
        }
        try {
            URLConnection connection = url.openConnection();
            InputStream in = connection.getInputStream();
            if (connection instanceof JarURLConnection jar) {
                // As URLClassLoader does: Java shares and caches these jars, so close() closes them
                openedJars.add(jar.getJarFile());
            }
            return in;
        } catch (IOException e) {
            return null;
        }
    }

    /** The jar a jar: URL points into, if it's one of this loader's own, or null. */
    private Path ownJarOf(URL url, String name) {
        if (!url.getProtocol().equals("jar")) {
            return null;
        }
        try {
            Path file = fileOf(codeSourceOf(url, name));
            return file != null && ownSources.contains(file) ? file : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Opens a file in one of this loader's own jars or folders, looking nowhere else. Mixin's
     * service reads each mod's config from that mod's jar this way, instead of searching the
     * whole class path for it.
     */
    @Override
    public InputStream open(Path source, String name) throws IOException {
        Path fileName = source.getFileName();
        if (fileName == null || !fileName.toString().toLowerCase(Locale.ROOT).endsWith(".jar")) {
            Path file = source.resolve(name);
            return Files.isRegularFile(file) ? Files.newInputStream(file) : null;
        }
        try {
            JarFile jar = jar(source.toAbsolutePath().normalize());
            ZipEntry entry = jar.getEntry(name);
            return entry == null ? null : jar.getInputStream(entry);
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    private static boolean isParentOnly(String name) {
        for (String prefix : PARENT_ONLY) {
            if (name.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /** Runs Mixin, or another processor, on every class after Quench's own patches. */
    void process(ClassProcessor processor) {
        this.processor = processor;
    }

    /** Whether this loader has already defined the class. */
    @Override
    public boolean hasLoaded(String name) {
        return findLoadedClass(name) != null;
    }

    /**
     * Defines the class if it lives in one of this loader's own jars or the processor generates it,
     * or returns null. A class the transform cache has is defined from there without looking in
     * the jars at all, and one it knows is elsewhere goes to the parent without looking either.
     */
    private Class<?> defineGameClass(String name) throws ClassNotFoundException {
        ClassProcessor processor = this.processor;
        Path devFolder = devClasses.get(name);
        if (devFolder != null) {
            byte[] original = readDevClass(devFolder, name);
            devClassBytes.put(name, original);
            byte[] bytes = transformer.targets(name) ? transformer.transform(name, original) : original;
            return define(name, bytes, toUrl(devFolder.toUri().toString()), processor);
        }
        TransformCache.Entry cached = cache.get(name);
        if (cached != null && !verifyCache) {
            return cached instanceof TransformCache.Stored stored ? define(name, stored.bytes(), stored.source(), processor) : generated(name, processor);
        }

        String path = name.replace('.', '/') + ".class";
        URL url = findResource(path);
        if (url == null) {
            if (cached == null) {
                cache.putElsewhere(name);
            } else if (!(cached instanceof TransformCache.Elsewhere)) {
                LOGGER.warn("Transform cache had {} though no jar has it any more", name);
                cache.putElsewhere(name);
            }
            return generated(name, processor);
        }

        URL source = codeSourceOf(url, path);
        byte[] original = read(url, path, name);
        byte[] bytes = transformer.targets(name) ? transformer.transform(name, original) : original;
        byte[] patched = bytes == original ? null : bytes;
        if (cached == null) {
            cache.putFound(name, source, path, patched);
        } else if (!matches(cached, source, bytes, patched != null)) {
            LOGGER.warn("Transform cache held stale bytes for {}; using fresh ones", name);
            cache.putFound(name, source, path, patched);
        }
        return define(name, bytes, source, processor);
    }

    /**
     * Defines a class from its bytes before Mixin: a buffer from the mapped cache file, or an array.
     * Mixin, when it runs, sees every class, on top of Quench's patches, every launch.
     */
    private Class<?> define(String name, Object bytes, URL source, ClassProcessor processor) {
        definePackageOf(name);
        CodeSource codeSource = codeSources.computeIfAbsent(source.toString(), location -> new CodeSource(source, (CodeSigner[]) null));
        if (processor == null) {
            return bytes instanceof ByteBuffer cached
                    // Straight from the mapped cache file; the bytes never land on the heap
                    ? defineClass(name, cached.duplicate(), codeSource)
                    : defineClass(name, (byte[]) bytes, 0, ((byte[]) bytes).length, codeSource);
        }
        byte[] processed = processor.process(name, bytes instanceof ByteBuffer cached ? toArray(cached) : (byte[]) bytes);
        return defineClass(name, processed, 0, processed.length, codeSource);
    }

    /**
     * A class's bytes as they are in its jar, before Quench's patches or Mixin, or null if neither
     * this loader's jars nor the parent have it. Mixin reads classes this way without defining
     * them: its Mixin classes, and classes whose hierarchy it checks. The cache serves those it
     * holds as found, and records the rest for the next launch, except classes Quench patches,
     * whose entry has to come from defining them.
     */
    @Override
    public byte[] originalBytes(String name) throws ClassNotFoundException, IOException {
        String path = name.replace('.', '/') + ".class";
        Path devFolder = devClasses.get(name);
        if (devFolder != null) {
            // Such as the mod's own Mixin classes: read fresh, never cached, since they change as the mod is rebuilt
            byte[] bytes = readDevClass(devFolder, name);
            devClassBytes.putIfAbsent(name, bytes);
            return bytes;
        }
        if (!isParentOnly(name)) {
            TransformCache.Entry cached = cache.get(name);
            if (!verifyCache && cached instanceof TransformCache.Stored stored && !stored.patched()) {
                return toArray(stored.bytes());
            }
            if (verifyCache || !(cached instanceof TransformCache.Elsewhere)) {
                URL url = findResource(path);
                if (url != null) {
                    byte[] bytes = read(url, path, name);
                    if (cached == null && !transformer.targets(name)) {
                        cache.putRead(name, codeSourceOf(url, path), path);
                    }
                    return bytes;
                }
                if (cached == null) {
                    cache.putRead(name, null, path);
                }
            }
        }
        // A library's or the JDK's
        try (InputStream in = getParent().getResourceAsStream(path)) {
            return in == null ? null : in.readAllBytes();
        }
    }

    /** A class in none of the jars: one Mixin generates, such as an argument holder, or null for the parent's. */
    private Class<?> generated(String name, ClassProcessor processor) {
        byte[] generated = processor == null ? null : processor.generate(name);
        if (generated == null) {
            return null;
        }
        definePackageOf(name);
        return defineClass(name, generated, 0, generated.length, (CodeSource) null);
    }

    private void definePackageOf(String className) {
        int lastDot = className.lastIndexOf('.');
        if (lastDot > 0) {
            String packageName = className.substring(0, lastDot);
            if (getDefinedPackage(packageName) == null) {
                try {
                    definePackage(packageName, null, null, null, null, null, null, null);
                } catch (IllegalArgumentException alreadyDefined) {
                    // Another thread defined it first
                }
            }
        }
    }

    // Hot reload: the mod being developed changes while the game runs

    /** Looks through the dev folders again, so classes added since the game started load from there too. */
    void rescanDevClasses() {
        devClasses = scanDevClasses();
    }

    boolean isDevClass(String name) {
        return devClasses.containsKey(name);
    }

    /**
     * A dev class whose class file changed since this loader defined it, or since Mixin read it.
     *
     * @param previous the bytes it was defined or read from
     * @param current  the class file's bytes now
     */
    record DevClassChange(String name, byte[] previous, byte[] current) {
    }

    /** The dev classes this loader has defined, or handed to Mixin, whose class files changed since, by name. */
    List<DevClassChange> changedDevClasses() {
        List<DevClassChange> changed = new ArrayList<>();
        for (Map.Entry<String, byte[]> entry : new TreeMap<>(devClassBytes).entrySet()) {
            Path folder = devClasses.get(entry.getKey());
            if (folder == null) {
                continue;
            }
            try {
                byte[] bytes = readDevClass(folder, entry.getKey());
                if (!Arrays.equals(bytes, entry.getValue())) {
                    changed.add(new DevClassChange(entry.getKey(), entry.getValue(), bytes));
                }
            } catch (ClassNotFoundException e) {
                // Deleted between the listing and now; see removedDevClasses
            }
        }
        return changed;
    }

    /** Dev classes this loader has defined whose class files are gone. A defined class can't be taken back. */
    List<String> removedDevClasses() {
        return devClassBytes.keySet().stream().filter(name -> !devClasses.containsKey(name)).sorted().toList();
    }

    /** Notes the bytes a dev class was redefined from, so it only counts as changed when it changes again. */
    void redefinedDevClass(String name, byte[] original) {
        devClassBytes.put(name, original);
    }

    /** What defining a class from these bytes would give, Quench's patches and Mixin included: the bytes to redefine it with. */
    byte[] definitionBytes(String name, byte[] original) {
        return afterMixin(name, transformer.targets(name) ? transformer.transform(name, original) : original);
    }

    /** A class's bytes after Mixin, from its bytes before: what Mixin makes of them now, a reloaded Mixin included. */
    byte[] afterMixin(String name, byte[] beforeMixin) {
        ClassProcessor processor = this.processor;
        return processor == null ? beforeMixin : processor.process(name, beforeMixin);
    }

    /** A class's bytes as defining it would make them, before Mixin: for applying a changed Mixin to a class already loaded. */
    byte[] beforeMixin(String name) throws ClassNotFoundException {
        Path devFolder = devClasses.get(name);
        if (devFolder != null) {
            byte[] original = readDevClass(devFolder, name);
            return transformer.targets(name) ? transformer.transform(name, original) : original;
        }
        if (cache.get(name) instanceof TransformCache.Stored stored) {
            return toArray(stored.bytes());
        }
        String path = name.replace('.', '/') + ".class";
        URL url = findResource(path);
        if (url == null) {
            throw new ClassNotFoundException(name);
        }
        byte[] original = read(url, path, name);
        return transformer.targets(name) ? transformer.transform(name, original) : original;
    }

    /** The class if this loader has defined it, or null. */
    Class<?> loadedClass(String name) {
        return findLoadedClass(name);
    }

    private static byte[] readDevClass(Path folder, String name) throws ClassNotFoundException {
        try {
            return Files.readAllBytes(folder.resolve(name.replace('.', '/') + ".class"));
        } catch (IOException e) {
            throw new ClassNotFoundException(name, e);
        }
    }

    private static byte[] toArray(ByteBuffer buffer) {
        ByteBuffer copy = buffer.duplicate();
        byte[] bytes = new byte[copy.remaining()];
        copy.get(bytes);
        return bytes;
    }

    /**
     * A class's bytes from where {@link #findResource} found it. Jars are read through this loader's
     * own handles, opened without checking signatures: the classes are defined without signers
     * anyway, and setting up the check for Minecraft's signed jar takes about 175 ms.
     */
    private byte[] read(URL url, String path, String name) throws ClassNotFoundException {
        try {
            Path file = url.getProtocol().equals("jar") ? fileOf(codeSourceOf(url, path)) : null;
            if (file != null) {
                JarFile jar = jar(file);
                ZipEntry entry = jar.getEntry(path);
                if (entry != null) {
                    try (InputStream in = jar.getInputStream(entry)) {
                        return in.readAllBytes();
                    }
                }
            }
            URLConnection connection = url.openConnection();
            try (InputStream in = connection.getInputStream()) {
                if (connection instanceof JarURLConnection jar) {
                    // Java shares and caches these jars, so close() has to close them, as URLClassLoader does
                    openedJars.add(jar.getJarFile());
                }
                return in.readAllBytes();
            }
        } catch (IOException | UncheckedIOException e) {
            throw new ClassNotFoundException(name, e);
        }
    }

    /**
     * One of this loader's jars, opened once, as the class path opens jars (so a multi-release jar
     * gives the same version of a class) but without checking signatures.
     */
    private JarFile jar(Path file) {
        return jars.computeIfAbsent(file, path -> {
            try {
                return new JarFile(path.toFile(), false, ZipFile.OPEN_READ, JarFile.runtimeVersion());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    /** The file a file: URL names, absolute and normalized, or null for any other URL. */
    private static Path fileOf(URL url) {
        if (!url.getProtocol().equals("file")) {
            return null;
        }
        try {
            return Path.of(url.toURI()).toAbsolutePath().normalize();
        } catch (URISyntaxException | IllegalArgumentException e) {
            return null;
        }
    }

    @Override
    public void close() throws IOException {
        IOException failure = null;
        try {
            super.close();
        } catch (IOException e) {
            failure = e;
        }
        List<JarFile> all = new ArrayList<>(openedJars);
        all.addAll(jars.values());
        openedJars.clear();
        jars.clear();
        for (JarFile jar : all) {
            try {
                jar.close();
            } catch (IOException e) {
                if (failure == null) {
                    failure = e;
                } else {
                    failure.addSuppressed(e);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    /** Whether a cached entry is what's in the jars now: the same source, bytes and patching. */
    private static boolean matches(TransformCache.Entry cached, URL source, byte[] bytes, boolean patched) {
        return cached instanceof TransformCache.Stored stored && stored.patched() == patched
                && stored.source().toString().equals(source.toString()) && stored.bytes().duplicate().equals(ByteBuffer.wrap(bytes));
    }

    /** The jar or directory a resource URL points into. */
    static URL codeSourceOf(URL resource, String path) {
        String url = resource.toString();
        if (url.startsWith("jar:")) {
            return toUrl(url.substring("jar:".length(), url.lastIndexOf("!/")));
        }
        return toUrl(url.substring(0, url.length() - path.length()));
    }

    private static URL toUrl(String url) {
        try {
            return URI.create(url).toURL();
        } catch (MalformedURLException e) {
            throw new UncheckedIOException(e);
        }
    }
}
