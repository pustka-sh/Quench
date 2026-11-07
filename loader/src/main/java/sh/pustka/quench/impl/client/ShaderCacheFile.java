package sh.pustka.quench.impl.client;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The shader cache's file: what compiling each render pipeline gave, as {@link ShaderCache}
 * records it. Entries are found by pipeline through an index read with the file, and each is
 * only decoded when its pipeline is compiled.
 *
 * <p>The file, big-endian: {@code "QSHD"}, the format version, the cache key, the number of
 * pipelines, then each pipeline's location and the length and bytes of its entry. Strings are
 * length-prefixed UTF-8, as shader sources can pass the 64 KB {@code writeUTF} allows.
 */
final class ShaderCacheFile {
    static final int MAGIC = 0x51534844;
    static final int VERSION = 1;

    /** One stage of a pipeline: its name and entry point, its type, and its SPIR-V. */
    record Stage(String name, String entryPoint, String type, byte[] spirv) {
        @Override
        public boolean equals(Object other) {
            return other instanceof Stage stage && name.equals(stage.name) && entryPoint.equals(stage.entryPoint) && type.equals(stage.type)
                    && Arrays.equals(spirv, stage.spirv);
        }

        @Override
        public int hashCode() {
            return name.hashCode() * 31 + Arrays.hashCode(spirv);
        }
    }

    /**
     * What compiling one pipeline gave.
     *
     * @param fingerprint    the pipeline's definition and stage sources, which must match to use the entry
     * @param vertexBuffers  each as its buffer slot, stride and step rate
     * @param attribBindings each as its buffer slot, location, offset and format
     * @param uniforms       the pipeline's uniforms the shaders use, by name, in binding order
     * @param glsl           each stage's GLSL for the OpenGL backend, or null if it wasn't made
     */
    record Pipeline(String location, String fingerprint, List<Stage> stages, List<int[]> vertexBuffers, List<Attrib> attribBindings,
                    List<String> uniforms, List<String> glsl) {
        Pipeline withGlsl(List<String> glsl) {
            return new Pipeline(location, fingerprint, stages, vertexBuffers, attribBindings, uniforms, glsl);
        }

        boolean sameAs(Pipeline other) {
            return location.equals(other.location) && fingerprint.equals(other.fingerprint) && stages.equals(other.stages)
                    && sameRows(vertexBuffers, other.vertexBuffers) && attribBindings.equals(other.attribBindings) && uniforms.equals(other.uniforms);
        }

        private static boolean sameRows(List<int[]> a, List<int[]> b) {
            if (a.size() != b.size()) {
                return false;
            }
            for (int i = 0; i < a.size(); i++) {
                if (!Arrays.equals(a.get(i), b.get(i))) {
                    return false;
                }
            }
            return true;
        }
    }

    /** A vertex attribute's binding, its format by name. */
    record Attrib(int bufferSlot, int location, int offset, String format) {
    }

    /** A file's entries by pipeline location, each read only when asked for. */
    record Contents(Map<String, ByteBuffer> entries) {
        Pipeline pipeline(String location) {
            ByteBuffer entry = entries.get(location);
            return entry == null ? null : decode(location, entry.duplicate());
        }
    }

    private ShaderCacheFile() {
    }

    static void write(Path file, String key, List<Pipeline> pipelines) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(1 << 20);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            writeString(out, key);
            out.writeInt(pipelines.size());
            for (Pipeline pipeline : pipelines) {
                writeString(out, pipeline.location());
                byte[] entry = encode(pipeline);
                out.writeInt(entry.length);
                out.write(entry);
            }
        }
        Files.createDirectories(file.getParent());
        // Named by the clock, not by Files.createTempFile, whose random names start SecureRandom
        Path temp = file.resolveSibling(file.getFileName() + "." + Long.toHexString(System.nanoTime()) + ".tmp");
        try {
            Files.write(temp, bytes.toByteArray());
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /**
     * Reads a file's index, or returns null if it isn't one of this version for this key. A file
     * that's cut short or otherwise broken throws.
     */
    static Contents read(Path file, String key) throws IOException {
        ByteBuffer data = ByteBuffer.wrap(Files.readAllBytes(file));
        try {
            if (data.getInt() != MAGIC || data.getInt() != VERSION || !readString(data).equals(key)) {
                return null;
            }
            int count = ModelCacheFile.count(data);
            Map<String, ByteBuffer> entries = new HashMap<>(count * 2);
            for (int i = 0; i < count; i++) {
                String location = readString(data);
                int length = ModelCacheFile.count(data);
                entries.put(location, data.slice(data.position(), length));
                data.position(data.position() + length);
            }
            return new Contents(entries);
        } catch (RuntimeException e) {
            throw new IOException("Shader cache file " + file + " is broken", e);
        }
    }

    private static byte[] encode(Pipeline pipeline) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            writeString(out, pipeline.fingerprint());
            out.writeInt(pipeline.stages().size());
            for (int i = 0; i < pipeline.stages().size(); i++) {
                Stage stage = pipeline.stages().get(i);
                writeString(out, stage.name());
                writeString(out, stage.entryPoint());
                writeString(out, stage.type());
                out.writeInt(stage.spirv().length);
                out.write(stage.spirv());
                String glsl = pipeline.glsl() == null ? null : pipeline.glsl().get(i);
                out.writeBoolean(glsl != null);
                if (glsl != null) {
                    writeString(out, glsl);
                }
            }
            out.writeInt(pipeline.vertexBuffers().size());
            for (int[] buffer : pipeline.vertexBuffers()) {
                out.writeInt(buffer[0]);
                out.writeInt(buffer[1]);
                out.writeInt(buffer[2]);
            }
            out.writeInt(pipeline.attribBindings().size());
            for (Attrib attrib : pipeline.attribBindings()) {
                out.writeInt(attrib.bufferSlot());
                out.writeInt(attrib.location());
                out.writeInt(attrib.offset());
                writeString(out, attrib.format());
            }
            out.writeInt(pipeline.uniforms().size());
            for (String uniform : pipeline.uniforms()) {
                writeString(out, uniform);
            }
        }
        return bytes.toByteArray();
    }

    private static Pipeline decode(String location, ByteBuffer in) {
        String fingerprint = readString(in);
        int stageCount = ModelCacheFile.count(in);
        List<Stage> stages = new ArrayList<>(stageCount);
        List<String> glsl = new ArrayList<>(stageCount);
        boolean allGlsl = true;
        for (int i = 0; i < stageCount; i++) {
            String name = readString(in);
            String entryPoint = readString(in);
            String type = readString(in);
            byte[] spirv = new byte[ModelCacheFile.count(in)];
            in.get(spirv);
            stages.add(new Stage(name, entryPoint, type, spirv));
            if (in.get() != 0) {
                glsl.add(readString(in));
            } else {
                glsl.add(null);
                allGlsl = false;
            }
        }
        int bufferCount = ModelCacheFile.count(in);
        List<int[]> vertexBuffers = new ArrayList<>(bufferCount);
        for (int i = 0; i < bufferCount; i++) {
            vertexBuffers.add(new int[] {in.getInt(), in.getInt(), in.getInt()});
        }
        int attribCount = ModelCacheFile.count(in);
        List<Attrib> attribs = new ArrayList<>(attribCount);
        for (int i = 0; i < attribCount; i++) {
            attribs.add(new Attrib(in.getInt(), in.getInt(), in.getInt(), readString(in)));
        }
        int uniformCount = ModelCacheFile.count(in);
        List<String> uniforms = new ArrayList<>(uniformCount);
        for (int i = 0; i < uniformCount; i++) {
            uniforms.add(readString(in));
        }
        return new Pipeline(location, fingerprint, List.copyOf(stages), List.copyOf(vertexBuffers), List.copyOf(attribs), List.copyOf(uniforms),
                allGlsl ? List.copyOf(glsl) : null);
    }

    private static void writeString(DataOutputStream out, String string) throws IOException {
        byte[] utf8 = string.getBytes(StandardCharsets.UTF_8);
        out.writeInt(utf8.length);
        out.write(utf8);
    }

    private static String readString(ByteBuffer data) {
        int length = ModelCacheFile.count(data);
        String string = new String(data.array(), data.arrayOffset() + data.position(), length, StandardCharsets.UTF_8);
        data.position(data.position() + length);
        return string;
    }
}
