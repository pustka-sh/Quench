package sh.pustka.quench.impl.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiFunction;

import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.ShaderSource;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

class ShaderCacheTest {
    @Test
    void aFingerprintFollowsThePipelineAndItsSources() {
        List<RenderPipeline> pipelines = RenderPipelines.requiredPipelines();
        RenderPipeline pipeline = pipelines.getFirst();
        ShaderSource sources = source((id, type) -> "// " + type + " source of " + id);
        String fingerprint = ShaderCache.fingerprint(pipeline, sources);

        assertEquals(fingerprint, ShaderCache.fingerprint(pipeline, source((id, type) -> "// " + type + " source of " + id)), "same inputs, same fingerprint");
        assertNotEquals(fingerprint, ShaderCache.fingerprint(pipeline,
                source((id, type) -> type == ShaderType.FRAGMENT ? "// changed" : "// " + type + " source of " + id)), "a stage's source changed");
        assertNotEquals(fingerprint, ShaderCache.fingerprint(pipeline, source((id, type) -> null)), "the sources are missing");

        Set<String> all = new HashSet<>();
        pipelines.forEach(each -> all.add(ShaderCache.fingerprint(each, sources)));
        assertEquals(pipelines.size(), all.size(), "every pipeline has its own fingerprint");
        assertTrue(pipelines.size() > 100, "found " + pipelines.size() + " pipelines");
    }
    private static ShaderSource source(BiFunction<Identifier, ShaderType, String> shaders) {
        return new ShaderSource() {
            @Override
            public String getShader(Identifier id, ShaderType type) {
                return shaders.apply(id, type);
            }

            @Override
            public CachedIncludeSource getInclude(Identifier id) {
                return null;
            }

            @Override
            public void close() {
            }
        };
    }
}
