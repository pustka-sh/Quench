package sh.pustka.tongs.minecraft;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JetBrainsRuntimeTest {

    /** A Java home with a release file and a java executable, as an installed JDK has. */
    private static Path javaHome(Path folder, String implementor, String version) throws IOException {
        Files.createDirectories(folder.resolve("bin"));
        Files.writeString(JetBrainsRuntime.executable(folder), "");
        Files.writeString(folder.resolve("release"), "IMPLEMENTOR=\"" + implementor + "\"\nJAVA_VERSION=\"" + version + "\"\n");
        return folder;
    }

    @Test
    void picksTheNewestJetBrainsRuntimeOfTheVersion(@TempDir Path temp) throws IOException {
        Path older = javaHome(temp.resolve("a"), "JetBrains s.r.o.", "25.0.2");
        Path newer = javaHome(temp.resolve("b"), "JetBrains s.r.o.", "25.0.4");
        Path temurin = javaHome(temp.resolve("c"), "Eclipse Adoptium", "25.0.9");
        Path otherVersion = javaHome(temp.resolve("d"), "JetBrains s.r.o.", "21.0.8");

        assertEquals(newer, JetBrainsRuntime.find(25, List.of(older, temurin, newer, otherVersion, temp.resolve("missing"))));
        assertEquals(otherVersion, JetBrainsRuntime.find(21, List.of(older, otherVersion)));
        assertNull(JetBrainsRuntime.find(25, List.of(temurin, otherVersion)));
    }

    @Test
    void aRuntimeNeedsItsJavaExecutable(@TempDir Path temp) throws IOException {
        Path home = javaHome(temp.resolve("jbr"), "JetBrains s.r.o.", "25");
        assertTrue(JetBrainsRuntime.matches(home, 25));
        Files.delete(JetBrainsRuntime.executable(home));
        assertFalse(JetBrainsRuntime.matches(home, 25));
    }

    @Test
    void looksWhereIntellijAndGradleKeepThem(@TempDir Path temp) throws IOException {
        Path home = temp.resolve("home");
        Path localAppData = temp.resolve("local");
        Path intellij = javaHome(localAppData.resolve("Programs/IntelliJ IDEA/jbr"), "JetBrains s.r.o.", "25.0.4");
        Path downloaded = javaHome(home.resolve(".jdks/jbr-25.0.1"), "JetBrains s.r.o.", "25.0.1");
        Path toolbox = javaHome(localAppData.resolve("JetBrains/Toolbox/apps/intellij-idea-ultimate/jbr"), "JetBrains s.r.o.", "25.0.3");

        List<Path> candidates = JetBrainsRuntime.candidates(home, localAppData.toString(), null, "windows");

        assertTrue(candidates.containsAll(List.of(intellij, downloaded, toolbox)), candidates::toString);
        assertEquals(intellij, JetBrainsRuntime.find(25, candidates));
    }
}
