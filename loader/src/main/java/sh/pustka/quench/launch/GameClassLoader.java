package sh.pustka.quench.launch;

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
import java.nio.file.Path;
import java.security.CodeSigner;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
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
final class GameClassLoader extends URLClassLoader {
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
    /** This loader's own jars, by URL, opened without checking signatures. */
    private final Map<String, JarFile> jars = new ConcurrentHashMap<>();
    private final Set<JarFile> openedJars = ConcurrentHashMap.newKeySet();
    private volatile ClassProcessor processor;

    GameClassLoader(URL[] urls, ClassLoader parent, List<ClassPatch> patches) {
        this(urls, parent, patches, TransformCache.disabled(), false);
    }

    /** @param verifyCache patch every class anyway and report cached bytes that differ, for debugging the cache */
    GameClassLoader(URL[] urls, ClassLoader parent, List<ClassPatch> patches, TransformCache cache, boolean verifyCache) {
        super("quench-game", urls, parent);
        this.transformer = new Transformer(patches, this);
        this.cache = cache;
        this.verifyCache = verifyCache;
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
    boolean hasLoaded(String name) {
        return findLoadedClass(name) != null;
    }

    /**
     * Defines the class if it lives in one of this loader's own jars or the processor generates it,
     * or returns null. A class the transform cache has is defined from there without looking in
     * the jars at all, and one it knows is elsewhere goes to the parent without looking either.
     */
    private Class<?> defineGameClass(String name) throws ClassNotFoundException {
        ClassProcessor processor = this.processor;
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
    byte[] originalBytes(String name) throws ClassNotFoundException, IOException {
        String path = name.replace('.', '/') + ".class";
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
            if (url.getProtocol().equals("jar")) {
                JarFile jar = jar(codeSourceOf(url, path));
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
    private JarFile jar(URL source) {
        return jars.computeIfAbsent(source.toString(), location -> {
            try {
                return new JarFile(Path.of(source.toURI()).toFile(), false, ZipFile.OPEN_READ, JarFile.runtimeVersion());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            } catch (URISyntaxException | IllegalArgumentException e) {
                throw new UncheckedIOException(new IOException("Not a jar on disk: " + source, e));
            }
        });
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
