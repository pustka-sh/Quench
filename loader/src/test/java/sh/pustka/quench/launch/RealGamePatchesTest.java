package sh.pustka.quench.launch;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

/**
 * Every patch Quench makes, run against the real Minecraft jar on the test classpath: each must
 * find the code it changes. On a new Minecraft version, this lists every patch whose target moved,
 * which the game itself would only log as a warning.
 */
class RealGamePatchesTest {
    @Test
    void everyPatchFindsItsCodeInMinecraft() throws IOException {
        ClassFile classFile = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(
                ClassHierarchyResolver.ofResourceParsing(ClassLoader.getSystemClassLoader())
                        .orElse(ClassHierarchyResolver.defaultResolver()).cached()));
        Set<ClassPatch> patches = new LinkedHashSet<>(GamePatches.client());
        patches.addAll(GamePatches.server());
        List<String> missed = new ArrayList<>();
        for (ClassPatch patch : patches) {
            byte[] bytes;
            try (InputStream in = ClassLoader.getSystemResourceAsStream(patch.className().replace('.', '/') + ".class")) {
                if (in == null) {
                    missed.add(patch.className() + " isn't in Minecraft's jar (" + patch.description() + ")");
                    continue;
                }
                bytes = in.readAllBytes();
            }
            AtomicBoolean applied = new AtomicBoolean();
            classFile.transformClass(classFile.parse(bytes), patch.transform().apply(() -> applied.set(true)));
            if (!applied.get()) {
                missed.add(patch.className() + ": " + patch.description());
            }
        }
        assertEquals(List.of(), missed);
    }
}
