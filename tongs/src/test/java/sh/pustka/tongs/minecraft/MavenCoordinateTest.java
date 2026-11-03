package sh.pustka.tongs.minecraft;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class MavenCoordinateTest {

    @Test
    void pathsFollowTheMavenLayout() {
        MavenCoordinate natives = MavenCoordinate.parse("org.lwjgl:lwjgl:3.4.1:natives-windows");

        assertEquals("org/lwjgl/lwjgl/3.4.1/lwjgl-3.4.1-natives-windows.jar", natives.path("jar"));
        // Every classifier shares the module's one POM
        assertEquals("org/lwjgl/lwjgl/3.4.1/lwjgl-3.4.1.pom", natives.pomPath());
        assertEquals("org.lwjgl:lwjgl:3.4.1:natives-windows", natives.notation());
    }

    @Test
    void classifierIsOptional() {
        MavenCoordinate gson = MavenCoordinate.parse("com.google.code.gson:gson:2.14.0");

        assertEquals("com/google/code/gson/gson/2.14.0/gson-2.14.0.jar", gson.path("jar"));
        assertEquals("com.google.code.gson:gson:2.14.0", gson.notation());
    }

    @Test
    void rejectsMalformedNotations() {
        assertThrows(IllegalArgumentException.class, () -> MavenCoordinate.parse("just-a-name"));
    }
}
