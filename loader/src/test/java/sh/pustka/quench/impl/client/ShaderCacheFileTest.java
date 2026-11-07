package sh.pustka.quench.impl.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ShaderCacheFileTest {
    @TempDir
    Path folder;

    @Test
    void pipelinesComeBackAsTheyWereWritten() throws IOException {
        // GLSL can be longer than writeUTF's 64 KB
        String longGlsl = "#version 330\n" + "// padding\n".repeat(8000) + "void main() {}\n";
        ShaderCacheFile.Pipeline terrain = pipeline("minecraft:pipeline/solid_terrain", List.of("#version 330\nvoid main() {}\n", longGlsl));
        ShaderCacheFile.Pipeline gui = pipeline("minecraft:pipeline/gui", null);
        Path file = folder.resolve("shaders-abc.shaders");
        ShaderCacheFile.write(file, "key", List.of(terrain, gui));

        ShaderCacheFile.Contents read = ShaderCacheFile.read(file, "key");

        ShaderCacheFile.Pipeline readTerrain = read.pipeline("minecraft:pipeline/solid_terrain");
        assertTrue(readTerrain.sameAs(terrain));
        assertEquals(terrain.glsl(), readTerrain.glsl());
        ShaderCacheFile.Pipeline readGui = read.pipeline("minecraft:pipeline/gui");
        assertTrue(readGui.sameAs(gui));
        assertNull(readGui.glsl(), "a pipeline whose GLSL wasn't made has none");
        assertNull(read.pipeline("minecraft:pipeline/missing"));
        // Each read decodes afresh, so a caller can't change what the next one gets
        readTerrain.stages().getFirst().spirv()[0] = 99;
        assertTrue(read.pipeline("minecraft:pipeline/solid_terrain").sameAs(terrain));
        try (var leftovers = Files.list(folder)) {
            assertEquals(List.of(file), leftovers.toList(), "no temporary files left behind");
        }
    }

    @Test
    void sameAsComparesWhatTheEntryHolds() {
        ShaderCacheFile.Pipeline pipeline = pipeline("minecraft:pipeline/gui", null);

        assertTrue(pipeline.sameAs(pipeline("minecraft:pipeline/gui", List.of("a", "b"))), "the GLSL is compared apart");
        ShaderCacheFile.Stage stage = pipeline.stages().getFirst();
        byte[] otherSpirv = Arrays.copyOf(stage.spirv(), stage.spirv().length);
        otherSpirv[3]++;
        ShaderCacheFile.Pipeline otherSpirvPipeline = new ShaderCacheFile.Pipeline(pipeline.location(), pipeline.fingerprint(),
                List.of(new ShaderCacheFile.Stage(stage.name(), stage.entryPoint(), stage.type(), otherSpirv), pipeline.stages().get(1)),
                pipeline.vertexBuffers(), pipeline.attribBindings(), pipeline.uniforms(), null);
        assertFalse(pipeline.sameAs(otherSpirvPipeline));
        ShaderCacheFile.Pipeline otherBuffers = new ShaderCacheFile.Pipeline(pipeline.location(), pipeline.fingerprint(), pipeline.stages(),
                List.of(new int[] {0, 28, 1}), pipeline.attribBindings(), pipeline.uniforms(), null);
        assertFalse(pipeline.sameAs(otherBuffers));
        ShaderCacheFile.Pipeline otherUniforms = new ShaderCacheFile.Pipeline(pipeline.location(), pipeline.fingerprint(), pipeline.stages(),
                pipeline.vertexBuffers(), pipeline.attribBindings(), List.of("Projection", "DynamicTransforms"), null);
        assertFalse(pipeline.sameAs(otherUniforms), "uniforms in another binding order");
    }

    @Test
    void anEntryForOtherInputsOrAnotherVersionIsNotUsed() throws IOException {
        Path file = folder.resolve("entry.shaders");
        ShaderCacheFile.write(file, "device-as-it-was", List.of(pipeline("minecraft:pipeline/gui", null)));

        assertNull(ShaderCacheFile.read(file, "device-as-it-is-now"));
        Files.write(file, new byte[] {'Q', 'S', 'H', 'D', 0, 0, 0, 99});
        assertNull(ShaderCacheFile.read(file, "device-as-it-was"));
    }

    @Test
    void aFileCutShortIsAnError() throws IOException {
        Path file = folder.resolve("entry.shaders");
        ShaderCacheFile.write(file, "key", List.of(pipeline("minecraft:pipeline/gui", List.of("a", "b"))));
        byte[] whole = Files.readAllBytes(file);

        for (int length : new int[] {whole.length - 1, whole.length / 2, 20}) {
            Files.write(file, Arrays.copyOf(whole, length));
            assertThrows(IOException.class, () -> ShaderCacheFile.read(file, "key"), "cut to " + length + " bytes");
        }
    }

    private static ShaderCacheFile.Pipeline pipeline(String location, List<String> glsl) {
        byte[] vertex = new byte[1024];
        byte[] fragment = new byte[2048];
        for (int i = 0; i < fragment.length; i++) {
            fragment[i] = (byte) (i * 7);
            if (i < vertex.length) {
                vertex[i] = (byte) (i * 3);
            }
        }
        return new ShaderCacheFile.Pipeline(location, "fingerprint-of-" + location,
                List.of(new ShaderCacheFile.Stage("minecraft:core/gui", "main", "VERTEX", vertex),
                        new ShaderCacheFile.Stage("minecraft:core/gui", "main", "FRAGMENT", fragment)),
                List.of(new int[] {0, 24, 0}),
                List.of(new ShaderCacheFile.Attrib(0, 0, 0, "RGB32_SFLOAT"), new ShaderCacheFile.Attrib(0, 1, 12, "RGBA8_UNORM")),
                List.of("DynamicTransforms", "Projection"), glsl);
    }
}
