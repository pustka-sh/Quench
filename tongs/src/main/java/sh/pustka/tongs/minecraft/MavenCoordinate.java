package sh.pustka.tongs.minecraft;

/** A "group:name:version[:classifier]" coordinate, as used in version JSON library names. */
public record MavenCoordinate(String group, String name, String version, String classifier) {

    public static MavenCoordinate parse(String notation) {
        String[] parts = notation.split(":");
        if (parts.length < 3 || parts.length > 4) {
            throw new IllegalArgumentException("Not a Maven coordinate: " + notation);
        }
        return new MavenCoordinate(parts[0], parts[1], parts[2], parts.length == 4 ? parts[3] : null);
    }

    public String notation() {
        return group + ":" + name + ":" + version + (classifier == null ? "" : ":" + classifier);
    }

    /** Path of this artifact inside a Maven repository. */
    public String path(String extension) {
        return directory() + name + "-" + version + (classifier == null ? "" : "-" + classifier) + "." + extension;
    }

    /** Path of the POM shared by every classifier of this module version. */
    public String pomPath() {
        return directory() + name + "-" + version + ".pom";
    }

    private String directory() {
        return group.replace('.', '/') + "/" + name + "/" + version + "/";
    }
}
