package sh.pustka.quench.launch.mod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class ModMetadataTest {

    @Test
    void readsTheSpecsExample() throws ModLoadingException {
        ModMetadata mod = ModMetadata.parse("""
                {
                  "schema": 1,
                  "id": "examplemod",
                  "version": "1.0.0",
                  "name": "Example Mod",
                  "environment": "*",
                  "entrypoints": {
                    "main": ["com.example.ExampleMod"],
                    "client": ["com.example.ExampleClient"],
                    "server": []
                  },
                  "listeners": ["com.example.Listeners"],
                  "transformers": [],
                  "mixins": ["examplemod.mixins.json"],
                  "depends": { "quench": ">=0.1.0", "minecraft": "26.1.x" },
                  "breaks": {}
                }""", "example.jar");

        assertEquals("examplemod", mod.id());
        assertEquals("Example Mod", mod.name());
        assertEquals(List.of("com.example.ExampleMod"), mod.entrypoints().get("main"));
        assertEquals(List.of("examplemod.mixins.json"), mod.mixins());
        assertTrue(mod.depends().get("minecraft").contains(Version.parse("26.1.2")));
        assertTrue(mod.runsOn("client") && mod.runsOn("server"));
    }

    @Test
    void tongsRecordsWhichMinecraftAModIsTiedTo() throws ModLoadingException {
        ModMetadata locked = ModMetadata.parse("{\"schema\": 1, \"id\": \"locked\", \"version\": \"1.0.0\", \"versionLocked\": \"26.3\"}", "locked.jar");
        ModMetadata apiOnly = ModMetadata.parse("""
                {"schema": 1, "id": "portable", "version": "1.0.0", "depends": {"quench-api": "0.1.x"}}""", "portable.jar");

        assertEquals("26.3", locked.versionLocked());
        assertEquals(null, apiOnly.versionLocked());
        assertTrue(apiOnly.depends().get("quench-api").contains(Version.parse("0.1.0")));
    }

    @Test
    void nameDefaultsToTheIdAndEnvironmentToBothSides() throws ModLoadingException {
        ModMetadata mod = ModMetadata.parse("{\"schema\": 1, \"id\": \"tiny\", \"version\": \"0.1.0\"}", "tiny.jar");
        assertEquals("tiny", mod.name());
        assertEquals("*", mod.environment());
    }

    /** One launch should show every mistake in the file, not just the first. */
    @Test
    void reportsEveryProblemAtOnce() {
        ModLoadingException e = assertThrows(ModLoadingException.class, () -> ModMetadata.parse("""
                {"schema": 2, "id": "Bad Id", "version": "soon", "environment": "both",
                 "entrypoints": {"init": []}, "depends": {"quench": "newest"}, "colour": "red"}""", "broken.jar"));

        List<String> problems = e.problems();
        assertEquals(7, problems.size(), String.join("\n", problems));
        assertTrue(problems.stream().allMatch(p -> p.startsWith("broken.jar: quench.mod.json")));
        assertTrue(e.getMessage().contains("7 problems"));
    }

    @Test
    void reportsInvalidJson() {
        ModLoadingException e = assertThrows(ModLoadingException.class, () -> ModMetadata.parse("{\"id\": ", "cut.jar"));
        assertTrue(e.problems().getFirst().contains("isn't valid JSON"));
    }
}
