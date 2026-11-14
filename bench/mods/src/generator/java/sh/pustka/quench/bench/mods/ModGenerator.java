package sh.pustka.quench.bench.mods;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.imageio.ImageIO;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

/**
 * Writes mods for timing startup with many mods. Each is a copy of the template mod's classes
 * under a package of its own, with the feature class copied under numbered names, and assets
 * for what it registers: for each block a blockstate, a block model, an item definition and a
 * texture; for each item an item definition, a generated item model and a texture with a
 * transparent edge; and an English language file. Each mod also has three Mixins: one into
 * every block's constructor, and on the client one into the title screen and one into each tick.
 *
 * <p>For Fabric Loader the mods are the same bytes but for two things: a {@code fabric.mod.json}
 * instead of a {@code quench.mod.json}, and the template's entrypoint implements Fabric's
 * {@code ModInitializer}, which has the same {@code onInitialize()}. Jars given after the loader,
 * such as Fabric API, are copied in beside them.
 *
 * <p>The same arguments write the same bytes, so a mod that's already there is left alone and the
 * loader's caches stay warm. The folder ends up holding just this set: jars from an earlier,
 * bigger set or older extra jars are removed.
 *
 * <p>Usage: ModGenerator &lt;template classes&gt; &lt;mods folder&gt; &lt;mods&gt; &lt;blocks&gt; &lt;items&gt; &lt;feature classes&gt;
 * [quench|fabric] [extra jars...]
 */
public final class ModGenerator {
    private static final String TEMPLATE = "sh/pustka/quench/bench/mods/template/";
    private static final String PREFIX = "benchmod";
    private static final String QUENCH_INITIALIZER = "sh/pustka/quench/api/ModInitializer";
    private static final String FABRIC_INITIALIZER = "net/fabricmc/api/ModInitializer";
    /** Every zip entry gets this time, so the jars come out the same each time. */
    private static final long ENTRY_TIME = 1_767_225_600_000L;

    private ModGenerator() {
    }

    public static void main(String[] args) throws IOException {
        Path template = Path.of(args[0]);
        Path out = Path.of(args[1]);
        int count = Integer.parseInt(args[2]);
        int blocks = Integer.parseInt(args[3]);
        int items = Integer.parseInt(args[4]);
        int features = Integer.parseInt(args[5]);
        String loader = args.length > 6 ? args[6] : "quench";
        if (!loader.equals("quench") && !loader.equals("fabric")) {
            throw new IllegalArgumentException("The loader is quench or fabric, not " + loader);
        }
        boolean fabric = loader.equals("fabric");
        Map<String, byte[]> classes = templateClasses(template.resolve(TEMPLATE));
        Files.createDirectories(out);
        Set<String> wanted = new HashSet<>();
        int written = 0;
        long bytes = 0;
        for (int index = 0; index < count; index++) {
            String id = PREFIX + String.format(Locale.ROOT, "%03d", index);
            byte[] jar = jar(id, index, classes, blocks, items, features, fabric);
            Path file = out.resolve(id + ".jar");
            wanted.add(file.getFileName().toString());
            bytes += jar.length;
            if (write(file, jar)) {
                written++;
            }
        }
        for (int i = 7; i < args.length; i++) {
            Path extra = Path.of(args[i]);
            wanted.add(extra.getFileName().toString());
            write(out.resolve(extra.getFileName().toString()), Files.readAllBytes(extra));
        }
        int removed = 0;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(out, "*.jar")) {
            for (Path file : files) {
                if (!wanted.contains(file.getFileName().toString())) {
                    Files.delete(file);
                    removed++;
                }
            }
        }
        System.out.printf(Locale.ROOT, "%d %s mods in %s (%.1f MB): %d written, %d unchanged, %d removed; each with %d blocks, %d items and %d feature classes%s%n",
                count, loader, out, bytes / 1048576.0, written, count - written, removed, blocks, items, features,
                args.length > 7 ? "; beside them " + String.join(", ", Arrays.stream(args, 7, args.length).map(a -> Path.of(a).getFileName().toString()).toList()) : "");
    }

    /** Writes the file unless it already holds these bytes, and says whether it wrote. */
    private static boolean write(Path file, byte[] data) throws IOException {
        if (Files.isRegularFile(file) && Arrays.equals(Files.readAllBytes(file), data)) {
            return false;
        }
        Files.write(file, data);
        return true;
    }

    /** The template's class files, by path inside its package. */
    private static Map<String, byte[]> templateClasses(Path folder) throws IOException {
        Map<String, byte[]> classes = new TreeMap<>();
        try (Stream<Path> files = Files.walk(folder)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".class")).sorted().toList()) {
                classes.put(folder.relativize(file).toString().replace('\\', '/'), Files.readAllBytes(file));
            }
        }
        if (!classes.containsKey("TemplateMod.class") || !classes.containsKey("Feature.class")) {
            throw new IllegalStateException("The template's classes aren't in " + folder);
        }
        return classes;
    }

    private static byte[] jar(String id, int index, Map<String, byte[]> classes, int blocks, int items, int features, boolean fabric) throws IOException {
        String pkg = "sh/pustka/quench/bench/mods/" + id + "/";
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(64 * 1024);
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            if (fabric) {
                entry(zip, "fabric.mod.json", fabricMetadata(id, index));
            } else {
                entry(zip, "quench.mod.json", metadata(id, index));
            }
            entry(zip, id + ".mixins.json", mixins(id));
            for (Map.Entry<String, byte[]> template : classes.entrySet()) {
                String name = template.getKey();
                if (name.equals("Feature.class")) {
                    for (int feature = 0; feature < features; feature++) {
                        String copy = "Feature" + String.format(Locale.ROOT, "%02d", feature);
                        entry(zip, pkg + copy + ".class", remap(template.getValue(), pkg, copy, fabric));
                    }
                } else {
                    entry(zip, pkg + name, remap(template.getValue(), pkg, null, fabric));
                }
            }
            entry(zip, pkg + "counts.properties", "blocks=" + blocks + "\nitems=" + items + "\nfeatures=" + features + "\n");
            Random random = new Random(index * 7919L + 1);
            StringBuilder lang = new StringBuilder("{\n");
            for (int block = 0; block < blocks; block++) {
                String name = name("block", block);
                entry(zip, "assets/" + id + "/blockstates/" + name + ".json", "{\"variants\": {\"\": {\"model\": \"" + id + ":block/" + name + "\"}}}\n");
                entry(zip, "assets/" + id + "/models/block/" + name + ".json",
                        "{\"parent\": \"minecraft:block/cube_all\", \"textures\": {\"all\": \"" + id + ":block/" + name + "\"}}\n");
                entry(zip, "assets/" + id + "/items/" + name + ".json",
                        "{\"model\": {\"type\": \"minecraft:model\", \"model\": \"" + id + ":block/" + name + "\"}}\n");
                entry(zip, "assets/" + id + "/textures/block/" + name + ".png", png(texture(random, false)));
                lang.append("  \"block.").append(id).append('.').append(name).append("\": \"Bench Block ").append(index).append('.').append(block).append("\",\n");
            }
            for (int item = 0; item < items; item++) {
                String name = name("item", item);
                entry(zip, "assets/" + id + "/items/" + name + ".json",
                        "{\"model\": {\"type\": \"minecraft:model\", \"model\": \"" + id + ":item/" + name + "\"}}\n");
                entry(zip, "assets/" + id + "/models/item/" + name + ".json",
                        "{\"parent\": \"minecraft:item/generated\", \"textures\": {\"layer0\": \"" + id + ":item/" + name + "\"}}\n");
                entry(zip, "assets/" + id + "/textures/item/" + name + ".png", png(texture(random, true)));
                lang.append("  \"item.").append(id).append('.').append(name).append("\": \"Bench Item ").append(index).append('.').append(item).append("\",\n");
            }
            lang.append("  \"").append(id).append(".name\": \"Bench Mod ").append(index).append("\"\n}\n");
            entry(zip, "assets/" + id + "/lang/en_us.json", lang.toString());
        }
        return bytes.toByteArray();
    }

    /**
     * A template class under the mod's package; the feature class, under a numbered name too. For
     * Fabric, the entrypoint implements Fabric's {@code ModInitializer} instead of Quench's.
     */
    private static byte[] remap(byte[] template, String pkg, String featureName, boolean fabric) {
        Remapper remapper = new Remapper(Opcodes.ASM9) {
            @Override
            public String map(String internalName) {
                if (fabric && internalName.equals(QUENCH_INITIALIZER)) {
                    return FABRIC_INITIALIZER;
                }
                if (!internalName.startsWith(TEMPLATE)) {
                    return internalName;
                }
                String name = internalName.substring(TEMPLATE.length());
                return pkg + (featureName != null && name.equals("Feature") ? featureName : name);
            }
        };
        ClassWriter writer = new ClassWriter(0);
        new ClassReader(template).accept(new ClassRemapper(writer, remapper), 0);
        return writer.toByteArray();
    }

    private static String metadata(String id, int index) {
        return """
                {
                  "schema": 1,
                  "id": "%s",
                  "version": "1.0.%d",
                  "name": "Bench Mod %d",
                  "environment": "*",
                  "entrypoints": {
                    "main": ["sh.pustka.quench.bench.mods.%s.TemplateMod"]
                  },
                  "mixins": ["%s.mixins.json"],
                  "depends": {
                    "quench": "*",
                    "minecraft": "26.3.x"
                  }
                }
                """.formatted(id, index, index, id, id);
    }

    /** The same mod for Fabric Loader. It needs Fabric API, which loads its assets as a resource pack. */
    private static String fabricMetadata(String id, int index) {
        return """
                {
                  "schemaVersion": 1,
                  "id": "%s",
                  "version": "1.0.%d",
                  "name": "Bench Mod %d",
                  "environment": "*",
                  "entrypoints": {
                    "main": ["sh.pustka.quench.bench.mods.%s.TemplateMod"]
                  },
                  "mixins": ["%s.mixins.json"],
                  "depends": {
                    "fabricloader": "*",
                    "fabric-api": "*",
                    "minecraft": "26.3.x"
                  }
                }
                """.formatted(id, index, index, id, id);
    }

    private static String mixins(String id) {
        return """
                {
                  "required": true,
                  "minVersion": "0.8",
                  "package": "sh.pustka.quench.bench.mods.%s.mixin",
                  "compatibilityLevel": "JAVA_25",
                  "mixins": ["BlockBehaviourMixin"],
                  "client": ["TitleScreenMixin", "MinecraftMixin"],
                  "injectors": {
                    "defaultRequire": 1
                  }
                }
                """.formatted(id);
    }

    private static String name(String kind, int index) {
        return kind + "_" + String.format(Locale.ROOT, "%02d", index);
    }

    /** A 16x16 texture of noise around one color; an item's has a transparent edge, which item models extrude. */
    private static BufferedImage texture(Random random, boolean item) {
        BufferedImage image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        int base = random.nextInt(0xFFFFFF);
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                boolean edge = item && (Math.abs(x - 7.5) + Math.abs(y - 7.5) > 8);
                int shade = random.nextInt(48) - 24;
                int r = clamp(((base >> 16) & 0xFF) + shade);
                int g = clamp(((base >> 8) & 0xFF) + shade);
                int b = clamp((base & 0xFF) + shade);
                image.setRGB(x, y, edge ? 0 : 0xFF000000 | r << 16 | g << 8 | b);
            }
        }
        return image;
    }

    private static int clamp(int value) {
        return Math.max(0, Math.min(255, value));
    }

    private static byte[] png(BufferedImage image) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(image, "png", bytes);
        return bytes.toByteArray();
    }

    private static void entry(ZipOutputStream zip, String name, String text) throws IOException {
        entry(zip, name, text.getBytes(StandardCharsets.UTF_8));
    }

    private static void entry(ZipOutputStream zip, String name, byte[] data) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setTime(ENTRY_TIME);
        zip.putNextEntry(entry);
        zip.write(data);
        zip.closeEntry();
    }
}
