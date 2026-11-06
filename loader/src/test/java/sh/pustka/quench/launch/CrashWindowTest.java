package sh.pustka.quench.launch;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.ClassEntry;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CrashWindowTest {
    @TempDir
    Path mods;

    @Test
    void turningAModOffRenamesItsJar() throws Exception {
        Path jar = Files.write(mods.resolve("examplemod-1.0.0.jar"), new byte[] {1, 2, 3});

        Path off = CrashWindow.turnOff(jar);

        assertEquals(mods.resolve("examplemod-1.0.0.jar.disabled"), off);
        assertFalse(Files.exists(jar));
        assertArrayEquals(new byte[] {1, 2, 3}, Files.readAllBytes(off));
    }

    @Test
    void anOlderDisabledCopyIsKept() throws Exception {
        Path older = Files.write(mods.resolve("examplemod-1.0.0.jar.disabled"), new byte[] {9});
        Path jar = Files.write(mods.resolve("examplemod-1.0.0.jar"), new byte[] {1});

        Path off = CrashWindow.turnOff(jar);

        assertEquals(mods.resolve("examplemod-1.0.0.jar.disabled.2"), off);
        assertArrayEquals(new byte[] {9}, Files.readAllBytes(older));
    }

    @Test
    void aJarThatsGoneIsAnErrorStraightAway() {
        long start = System.nanoTime();

        assertThrows(NoSuchFileException.class, () -> CrashWindow.turnOff(mods.resolve("gone.jar")));
        assertFalse(System.nanoTime() - start > 1_000_000_000L, "doesn't wait for a jar that isn't there");
    }

    @Test
    void theWindowItselfNeedsOnlyTheJdk() throws IOException {
        // It runs in a process of its own, with only Quench's jar on the class path
        byte[] bytes;
        try (var in = CrashWindow.class.getResourceAsStream("CrashWindow.class")) {
            bytes = in.readAllBytes();
        }
        for (var entry : ClassFile.of().parse(bytes).constantPool()) {
            if (entry instanceof ClassEntry type) {
                String name = type.asInternalName();
                assertFalse(name.startsWith("net/minecraft/") || name.startsWith("com/mojang/") || name.startsWith("org/spongepowered/"), name);
            }
        }
    }
}
