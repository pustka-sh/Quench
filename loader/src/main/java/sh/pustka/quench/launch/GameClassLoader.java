package sh.pustka.quench.launch;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.JarURLConnection;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.URLConnection;
import java.nio.ByteBuffer;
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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Loads Minecraft's classes (and Quench's game-side hooks) itself instead of leaving them to
 * the system class loader, so each class passes through the {@link Transformer} first.
 * Libraries, the JDK and Quench's launch code still come from the parent.
 *
 * <p>Classes are defined without signers. The client jar is signed by Mojang, and mixing
 * patched (unsigned) and original (signed) classes in one package is rejected by the JVM.
 */
final class GameClassLoader extends URLClassLoader {
    private static final Logger LOGGER = LoggerFactory.getLogger("Quench");
    private static final List<String> PARENT_ONLY = List.of(
            "java.", "javax.", "jdk.", "sun.", "com.sun.", "org.xml.", "org.w3c.", "sh.pustka.quench.launch.");

    static {
        ClassLoader.registerAsParallelCapable();
    }

    private final Transformer transformer;
    private final TransformCache cache;
    private final boolean verifyCache;
    private final Map<String, CodeSource> codeSources = new ConcurrentHashMap<>();
    private final Set<JarFile> openedJars = ConcurrentHashMap.newKeySet();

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

    /** Defines the class if it lives in one of this loader's own jars, or returns null. */
    private Class<?> defineGameClass(String name) throws ClassNotFoundException {
        String path = name.replace('.', '/') + ".class";
        URL url = findResource(path);
        if (url == null) {
            return null;
        }

        int lastDot = name.lastIndexOf('.');
        if (lastDot > 0) {
            String packageName = name.substring(0, lastDot);
            if (getDefinedPackage(packageName) == null) {
                try {
                    definePackage(packageName, null, null, null, null, null, null, null);
                } catch (IllegalArgumentException alreadyDefined) {
                    // Another thread defined it first
                }
            }
        }
        CodeSource source = codeSources.computeIfAbsent(codeSourceOf(url, path).toString(),
                location -> new CodeSource(toUrl(location), (CodeSigner[]) null));

        if (!transformer.targets(name)) {
            byte[] bytes = read(url, name);
            return defineClass(name, bytes, 0, bytes.length, source);
        }
        TransformCache.Entry cached = cache.get(name);
        if (cached instanceof TransformCache.Patched patched && !verifyCache) {
            // Straight from the mapped cache file; the bytes never land on the heap
            return defineClass(name, patched.bytes().duplicate(), source);
        }
        byte[] original = read(url, name);
        if (cached instanceof TransformCache.Unchanged && !verifyCache) {
            return defineClass(name, original, 0, original.length, source);
        }
        byte[] bytes = transformer.transform(name, original);
        byte[] patched = bytes == original ? null : bytes;
        if (cached == null) {
            cache.put(name, patched);
        } else if (!matches(cached, patched)) {
            LOGGER.warn("Transform cache held stale bytes for {}; using freshly patched ones", name);
            cache.put(name, patched);
        }
        return defineClass(name, bytes, 0, bytes.length, source);
    }

    private byte[] read(URL url, String name) throws ClassNotFoundException {
        try {
            URLConnection connection = url.openConnection();
            try (InputStream in = connection.getInputStream()) {
                if (connection instanceof JarURLConnection jar) {
                    // Java shares and caches these jars, so close() has to close them, as URLClassLoader does
                    openedJars.add(jar.getJarFile());
                }
                return in.readAllBytes();
            }
        } catch (IOException e) {
            throw new ClassNotFoundException(name, e);
        }
    }

    @Override
    public void close() throws IOException {
        try {
            super.close();
        } finally {
            for (JarFile jar : openedJars) {
                jar.close();
            }
            openedJars.clear();
        }
    }

    /** Whether a cached entry equals a fresh result, where null means "unchanged". */
    private static boolean matches(TransformCache.Entry cached, byte[] patched) {
        if (cached instanceof TransformCache.Patched entry) {
            return patched != null && entry.bytes().duplicate().equals(ByteBuffer.wrap(patched));
        }
        return patched == null;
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
