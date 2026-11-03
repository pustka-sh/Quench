package sh.pustka.quench.launch;

import static org.junit.jupiter.api.Assertions.assertSame;

import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.ClassTransform;
import java.util.List;
import java.util.jar.JarFile;

import org.junit.jupiter.api.Test;

/** A broken or outdated patch must never stop a class from loading. */
class TransformerTest {
    private static final String MINECRAFT = "net.minecraft.client.Minecraft";

    private static byte[] fakeClass(String className) throws IOException {
        try (JarFile jar = new JarFile(System.getProperty("quench.test.fakeGame"));
             InputStream in = jar.getInputStream(jar.getEntry(className.replace('.', '/') + ".class"))) {
            return in.readAllBytes();
        }
    }

    private static Transformer transformer(ClassPatch patch) {
        return new Transformer(List.of(patch), TransformerTest.class.getClassLoader());
    }

    @Test
    void classesWithoutPatchesAreReturnedAsIs() throws IOException {
        byte[] original = fakeClass(MINECRAFT);
        Transformer transformer = transformer(new ClassPatch("net.minecraft.Other", "touch another class",
                applied -> ClassTransform.ACCEPT_ALL));

        assertSame(original, transformer.transform(MINECRAFT, original));
    }

    @Test
    void patchWhoseTargetIsMissingLeavesTheClassUnchanged() throws IOException {
        byte[] original = fakeClass(MINECRAFT);
        Transformer transformer = transformer(new ClassPatch(MINECRAFT, "change a method that isn't there",
                applied -> ClassTransform.transformingMethodBodies(
                        method -> method.methodName().equalsString("doesNotExist"),
                        (code, element) -> {
                            applied.run();
                            code.with(element);
                        })));

        assertSame(original, transformer.transform(MINECRAFT, original));
    }

    @Test
    void patchThatThrowsLeavesTheClassUnchanged() throws IOException {
        byte[] original = fakeClass(MINECRAFT);
        Transformer transformer = transformer(new ClassPatch(MINECRAFT, "fail on purpose",
                applied -> ClassTransform.transformingMethodBodies(method -> true, (code, element) -> {
                    throw new IllegalStateException("broken patch");
                })));

        assertSame(original, transformer.transform(MINECRAFT, original));
    }
}
