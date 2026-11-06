package sh.pustka.quench.impl.client;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One atlas's sprites as Quench caches them: each sprite's name, frame size, metadata and pixels,
 * exactly as its loader decoded them, before stitching or mipmapping touches them.
 *
 * <p>The file, big-endian: {@code "QATL"}, the format version and the cache key, the sprite count,
 * then for each sprite its name, frame width and height, image format, width and height, its
 * animation and texture metadata as JSON (empty when it has none), its other metadata as
 * name-and-JSON pairs, and its pixel bytes. Reading keeps the pixels in the one array the file is
 * read into; each sprite only says where its own are.
 */
record AtlasCacheFile(String key, List<Sprite> sprites, byte[] data) {
    static final int MAGIC = 0x5141544C;
    static final int VERSION = 1;

    /**
     * @param extra  metadata sections beyond animation and texture, by section name, as JSON
     * @param offset where the sprite's pixels start in the file's data
     */
    record Sprite(String name, int frameWidth, int frameHeight, String format, int width, int height,
                  String animation, String texture, Map<String, String> extra, int offset, int length) {
    }

    /** A sprite to write, with its own pixels. */
    record NewSprite(String name, int frameWidth, int frameHeight, String format, int width, int height,
                     String animation, String texture, Map<String, String> extra, byte[] pixels) {
    }

    /** Writes the sprites to a new file beside {@code file}, then moves it into place in one step. */
    static void write(Path file, String key, List<NewSprite> sprites) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(sprites.stream().mapToInt(s -> s.pixels().length + 256).sum());
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeUTF(key);
            out.writeInt(sprites.size());
            for (NewSprite sprite : sprites) {
                out.writeUTF(sprite.name());
                out.writeInt(sprite.frameWidth());
                out.writeInt(sprite.frameHeight());
                out.writeUTF(sprite.format());
                out.writeInt(sprite.width());
                out.writeInt(sprite.height());
                out.writeUTF(sprite.animation());
                out.writeUTF(sprite.texture());
                out.writeInt(sprite.extra().size());
                for (Map.Entry<String, String> entry : sprite.extra().entrySet()) {
                    out.writeUTF(entry.getKey());
                    out.writeUTF(entry.getValue());
                }
                out.writeInt(sprite.pixels().length);
                out.write(sprite.pixels());
            }
        }
        Files.createDirectories(file.getParent());
        Path temp = Files.createTempFile(file.getParent(), file.getFileName().toString(), ".tmp");
        try {
            Files.write(temp, bytes.toByteArray());
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /**
     * Reads a cache file, or returns null if it isn't one of this version for this key. A file
     * that's cut short or otherwise broken throws.
     */
    static AtlasCacheFile read(Path file, String key) throws IOException {
        byte[] data = Files.readAllBytes(file);
        ByteArrayInputStream bytes = new ByteArrayInputStream(data);
        DataInputStream in = new DataInputStream(bytes);
        if (in.readInt() != MAGIC || in.readInt() != VERSION || !in.readUTF().equals(key)) {
            return null;
        }
        int count = in.readInt();
        List<Sprite> sprites = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String name = in.readUTF();
            int frameWidth = in.readInt();
            int frameHeight = in.readInt();
            String format = in.readUTF();
            int width = in.readInt();
            int height = in.readInt();
            String animation = in.readUTF();
            String texture = in.readUTF();
            int extraCount = in.readInt();
            Map<String, String> extra = new LinkedHashMap<>();
            for (int e = 0; e < extraCount; e++) {
                extra.put(in.readUTF(), in.readUTF());
            }
            int length = in.readInt();
            int offset = data.length - bytes.available();
            if (length < 0 || offset + length > data.length) {
                throw new IOException("Sprite " + name + " runs past the end of " + file);
            }
            in.skipNBytes(length);
            sprites.add(new Sprite(name, frameWidth, frameHeight, format, width, height, animation, texture, extra, offset, length));
        }
        return new AtlasCacheFile(key, List.copyOf(sprites), data);
    }
}
