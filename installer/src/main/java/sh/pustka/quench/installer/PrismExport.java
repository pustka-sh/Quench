package sh.pustka.quench.installer;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Writes a Prism Launcher instance zip, which Prism opens with Add Instance, then Import. It holds
 * Minecraft and Quench as components, Quench's component in {@code patches/}, its jars in the
 * instance's own {@code libraries/} folder, and an icon.
 *
 * <p>Prism prefers components people import over loaders it builds in, and this is the format it
 * takes them in. The jars travel in the zip ({@code "MMC-hint": "local"}), so importing it needs
 * no repository but Mojang's.
 */
final class PrismExport {
    static final String UID = "sh.pustka.quench";
    private static final String ICON_KEY = "quench";

    private final Bundle bundle;
    private final Log log;

    PrismExport(Bundle bundle, Log log) {
        this.bundle = bundle;
        this.log = log;
    }

    /** {@code Quench-<minecraft>.zip}, the file name the installer suggests. */
    String defaultFileName() {
        return "Quench-" + bundle.minecraft + ".zip";
    }

    /** @param cds whether the instance's JVM arguments keep a class data archive; see {@link JvmFlags#cds} */
    void export(Path zip, boolean cds) throws IOException {
        Path parent = zip.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Path temp = Files.createTempFile(parent, zip.getFileName().toString(), ".part");
        try {
            try (OutputStream file = Files.newOutputStream(temp); ZipOutputStream out = new ZipOutputStream(file)) {
                put(out, "instance.cfg", instanceConfig(cds).getBytes(StandardCharsets.UTF_8));
                put(out, "mmc-pack.json", Json.write(pack()).getBytes(StandardCharsets.UTF_8));
                put(out, "patches/" + UID + ".json", Json.write(component()).getBytes(StandardCharsets.UTF_8));
                put(out, ICON_KEY + ".png", QuenchIcon.png());
                for (Bundle.Library library : bundle.libraries) {
                    put(out, "libraries/" + library.fileName(), bundle.read(library));
                }
            }
            Io.moveReplacing(temp, zip);
        } finally {
            Files.deleteIfExists(temp);
        }
        log.info("Wrote " + zip + ". In Prism Launcher, choose Add Instance, then Import, and pick this file.");
    }

    private static void put(ZipOutputStream out, String name, byte[] bytes) throws IOException {
        out.putNextEntry(new ZipEntry(name));
        out.write(bytes);
        out.closeEntry();
    }

    /** The instance's settings, in the Qt INI form Prism reads. The heap is Prism's own setting, not a JVM argument. */
    private String instanceConfig(boolean cds) {
        StringBuilder config = new StringBuilder();
        config.append("[General]\n");
        config.append("ConfigVersion=1.3\n");
        config.append("InstanceType=OneSix\n");
        config.append("name=Quench ").append(bundle.minecraft).append('\n');
        config.append("iconKey=").append(ICON_KEY).append('\n');
        // The same flags as the official launcher's Quench installation; Prism takes the heap as settings of its own
        config.append("OverrideJavaArgs=true\n");
        config.append("JvmArgs=").append(String.join(" ", JvmFlags.prism(cds ? "quench-" + bundle.minecraft + ".jsa" : null))).append('\n');
        config.append("OverrideMemory=true\n");
        config.append("MinMemAlloc=").append(JvmFlags.CLIENT_MIN_HEAP_MB).append('\n');
        config.append("MaxMemAlloc=").append(JvmFlags.CLIENT_MAX_HEAP_MB).append('\n');
        return config.toString();
    }

    /** The instance's components: Minecraft, and Quench on top. Prism adds LWJGL, which Minecraft requires, by itself. */
    private Map<String, Object> pack() {
        Map<String, Object> minecraft = new LinkedHashMap<String, Object>();
        minecraft.put("cachedName", "Minecraft");
        minecraft.put("cachedVersion", bundle.minecraft);
        minecraft.put("important", true);
        minecraft.put("uid", "net.minecraft");
        minecraft.put("version", bundle.minecraft);

        Map<String, Object> quench = new LinkedHashMap<String, Object>();
        quench.put("cachedName", "Quench");
        quench.put("cachedRequires", requiresMinecraft());
        quench.put("cachedVersion", bundle.quench);
        quench.put("uid", UID);
        quench.put("version", bundle.quench);

        List<Object> components = new ArrayList<Object>();
        components.add(minecraft);
        components.add(quench);
        Map<String, Object> pack = new LinkedHashMap<String, Object>();
        pack.put("components", components);
        pack.put("formatVersion", 1);
        return pack;
    }

    /** Quench's component: it swaps the main class and adds its jars, which Prism finds in the instance's libraries folder. */
    Map<String, Object> component() {
        List<Object> libraries = new ArrayList<Object>();
        for (Bundle.Library library : bundle.libraries) {
            Map<String, Object> entry = new LinkedHashMap<String, Object>();
            entry.put("name", library.name);
            entry.put("MMC-hint", "local");
            libraries.add(entry);
        }
        Map<String, Object> component = new LinkedHashMap<String, Object>();
        component.put("formatVersion", 1);
        component.put("uid", UID);
        component.put("name", "Quench");
        component.put("version", bundle.quench);
        // After Minecraft and LWJGL, as other loaders' components go
        component.put("order", 10);
        component.put("requires", requiresMinecraft());
        component.put("mainClass", ClientInstall.MAIN_CLASS);
        component.put("libraries", libraries);
        return component;
    }

    private List<Object> requiresMinecraft() {
        Map<String, Object> requirement = new LinkedHashMap<String, Object>();
        requirement.put("equals", bundle.minecraft);
        requirement.put("uid", "net.minecraft");
        return new ArrayList<Object>(Collections.singletonList(requirement));
    }
}
