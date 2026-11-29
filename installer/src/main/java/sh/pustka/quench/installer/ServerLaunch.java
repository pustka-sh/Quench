package sh.pustka.quench.installer;

import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.util.Properties;

/**
 * The main class of a server's {@code quench-server.jar}, which the installer copies into it. The
 * jar's manifest puts Quench, Minecraft and their libraries on the class path, so this only hands
 * over to Quench's server entry, after one check: Quench and Minecraft 26.x need Java 25, and an
 * older Java gets a sentence saying so instead of a class-version error.
 *
 * <p>It's compiled for Java 8 like the rest of the installer, and uses nothing else from it.
 */
public final class ServerLaunch {
    static final String QUENCH_SERVER = "sh.pustka.quench.launch.QuenchServer";
    /** What the installer wrote beside this class: the Minecraft and Java versions this server needs. */
    static final String SETTINGS = "server-launch.properties";

    private ServerLaunch() {
    }

    public static void main(String[] args) throws Throwable {
        Class<?> server;
        try {
            server = Class.forName(QUENCH_SERVER);
        } catch (UnsupportedClassVersionError e) {
            Properties settings = settings();
            String java = settings.getProperty("java", "25");
            System.err.println("Minecraft " + settings.getProperty("minecraft", "") + " and Quench need Java " + java + " or newer, but this server"
                    + " was started with Java " + System.getProperty("java.version") + " from " + System.getProperty("java.home")
                    + ". Start it with Java " + java + " or newer.");
            System.exit(1);
            return;
        } catch (ClassNotFoundException e) {
            System.err.println("Quench's loader is missing from this server's libraries folder."
                    + " Run the Quench installer for this folder again: java -jar quench-installer.jar server");
            System.exit(1);
            return;
        }
        try {
            server.getMethod("main", String[].class).invoke(null, (Object) args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static Properties settings() {
        Properties settings = new Properties();
        try (InputStream in = ServerLaunch.class.getResourceAsStream(SETTINGS)) {
            if (in != null) {
                settings.load(in);
            }
        } catch (Exception e) {
            // Only for the message; the defaults say enough
        }
        return settings;
    }
}
