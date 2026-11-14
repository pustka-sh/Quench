package sh.pustka.tongs.worker;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Checks a {@code quench.mod.json} with the Quench version the mod is built against, so the build
 * applies exactly the rules the game will. Quench's classes are loaded on their own, apart from
 * Tongs', since Quench is compiled for the game's Java.
 */
final class QuenchMetadata {
    static final String PARSER = "sh.pustka.quench.launch.mod.ModMetadata";
    static final String PROBLEMS = "sh.pustka.quench.launch.mod.ModLoadingException";

    private QuenchMetadata() {
    }

    /**
     * Every problem Quench's parser finds, an empty list if there are none, or null if that Quench
     * has no parser to call.
     *
     * @param classpath Quench's jar, and Gson, which Quench gets from Minecraft at runtime
     * @param source    what the problems say they're about, such as the project's name
     */
    @SuppressWarnings("unchecked")
    static List<String> problems(List<Path> classpath, String json, String source) throws ReflectiveOperationException {
        List<URL> urls = new ArrayList<>();
        for (Path path : classpath) {
            try {
                urls.add(path.toUri().toURL());
            } catch (MalformedURLException e) {
                throw new IllegalArgumentException(e);
            }
        }
        URLClassLoader loader = new URLClassLoader("quench", urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader());
        try {
            Class<?> parser;
            try {
                parser = Class.forName(PARSER, true, loader);
            } catch (ClassNotFoundException e) {
                return null;
            }
            Method parse = parser.getMethod("parse", String.class, String.class);
            try {
                parse.invoke(null, json, source);
                return List.of();
            } catch (InvocationTargetException e) {
                Throwable cause = e.getCause();
                if (cause != null && cause.getClass().getName().equals(PROBLEMS)) {
                    return List.copyOf((List<String>) cause.getClass().getMethod("problems").invoke(cause));
                }
                throw e;
            }
        } finally {
            try {
                loader.close();
            } catch (IOException e) {
                // The answer is already in; the jars are closed when the worker exits anyway
            }
        }
    }
}
