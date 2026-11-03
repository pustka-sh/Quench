package sh.pustka.quench.launch;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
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

/**
 * Loads Minecraft's classes (and Quench's game-side hooks) itself instead of leaving them to
 * the system class loader, so each class passes through the {@link Transformer} first.
 * Libraries, the JDK and Quench's launch code still come from the parent.
 *
 * <p>Classes are defined without signers. The client jar is signed by Mojang, and mixing
 * patched (unsigned) and original (signed) classes in one package is rejected by the JVM.
 */
final class GameClassLoader extends URLClassLoader {
    private static final List<String> PARENT_ONLY = List.of(
            "java.", "javax.", "jdk.", "sun.", "com.sun.", "org.xml.", "org.w3c.", "sh.pustka.quench.launch.");

    static {
        ClassLoader.registerAsParallelCapable();
    }

    private final Transformer transformer;
    private final Map<String, CodeSource> codeSources = new ConcurrentHashMap<>();

    GameClassLoader(URL[] urls, ClassLoader parent, List<ClassPatch> patches) {
        super("quench-game", urls, parent);
        this.transformer = new Transformer(patches, this);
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
        byte[] bytes;
        try (InputStream in = url.openStream()) {
            bytes = in.readAllBytes();
        } catch (IOException e) {
            throw new ClassNotFoundException(name, e);
        }
        bytes = transformer.transform(name, bytes);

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
        return defineClass(name, bytes, 0, bytes.length, source);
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
