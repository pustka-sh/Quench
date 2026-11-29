package sh.pustka.quench.installer;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Properties;

/**
 * What this installer installs: one Quench build for one Minecraft version, and the jars it runs
 * on that Minecraft doesn't ship. The build lists them in {@code quench-installer.properties} and
 * puts each jar inside the installer, under {@code bundle/} at its Maven path.
 */
final class Bundle {
    static final String LOADER_GROUP = "sh.pustka.quench";

    /** The Minecraft version this Quench build patches, such as 26.3. */
    final String minecraft;
    /** Quench's own version. */
    final String quench;
    final List<Library> libraries;

    Bundle(String minecraft, String quench, List<Library> libraries) {
        this.minecraft = minecraft;
        this.quench = quench;
        this.libraries = Collections.unmodifiableList(libraries);
    }

    static Bundle load() throws IOException {
        Properties properties = new Properties();
        try (InputStream in = Bundle.class.getResourceAsStream("/quench-installer.properties")) {
            if (in == null) {
                throw new IOException("This installer has no quench-installer.properties inside it; it was built wrong");
            }
            properties.load(in);
        }
        List<Library> libraries = new ArrayList<Library>();
        for (int i = 0; properties.getProperty("library." + i + ".name") != null; i++) {
            libraries.add(new Library(properties.getProperty("library." + i + ".name"),
                    properties.getProperty("library." + i + ".repository", "")));
        }
        return new Bundle(properties.getProperty("minecraft"), properties.getProperty("quench"), libraries);
    }

    /** The version id launchers show for this build, such as {@code quench-0.1.0-26.3}. */
    String versionId() {
        return "quench-" + quench + "-" + minecraft;
    }

    /** A jar's bytes, from inside the installer. */
    byte[] read(Library library) throws IOException {
        try (InputStream in = Bundle.class.getResourceAsStream("/bundle/" + library.path)) {
            if (in == null) {
                throw new IOException("This installer is missing " + library.path + "; it was built wrong");
            }
            return Io.readAll(in);
        }
    }

    /** A bundled jar, by its Maven coordinates. */
    static final class Library {
        /** {@code group:artifact:version}. */
        final String name;
        final String group;
        final String artifact;
        final String version;
        /** Where it sits in a Maven repository, and in a launcher's libraries folder. */
        final String path;
        /** The Maven repository launchers can fetch it from again, ending in '/'; empty when none serves it. */
        final String repository;

        Library(String name, String repository) {
            String[] parts = name.split(":");
            if (parts.length != 3) {
                throw new IllegalArgumentException("Not a group:artifact:version name: " + name);
            }
            this.name = name;
            this.group = parts[0];
            this.artifact = parts[1];
            this.version = parts[2];
            this.path = group.replace('.', '/') + "/" + artifact + "/" + version + "/" + fileName();
            this.repository = repository;
        }

        String fileName() {
            return artifact + "-" + version + ".jar";
        }

        /** The jar's download URL, or "" when no repository serves it, as for snapshot builds of Quench. */
        String url() {
            return repository.isEmpty() ? "" : repository + path;
        }

        boolean isLoader() {
            return group.equals(LOADER_GROUP);
        }
    }
}
