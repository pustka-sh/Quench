package sh.pustka.tongs.worker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModChecksTest {
    @TempDir
    static Path temp;
    static Path stubs;
    static Path mod;
    /** A mod whose classes use only Quench's API, so it isn't tied to a Minecraft version. */
    static Path apiMod;
    /** A stand-in for Quench's metadata parser, which rejects a field named "bad". */
    static Path quench;

    @BeforeAll
    static void compile() throws IOException {
        stubs = TestCompiler.compile(Files.createDirectory(temp.resolve("stubs")), List.of(), TestCompiler.STUBS);
        mod = TestCompiler.compile(Files.createDirectory(temp.resolve("mod")), List.of(stubs), Map.of(
                "com.example.ExampleMod", """
                        package com.example;
                        public class ExampleMod implements sh.pustka.quench.api.ModInitializer { public void onInitialize() { } }
                        """,
                "com.example.ExampleClient", """
                        package com.example;
                        public class ExampleClient implements sh.pustka.quench.api.ClientModInitializer { public void onInitializeClient() { } }
                        """,
                "com.example.mixin.TitleScreenMixin", """
                        package com.example.mixin;
                        @org.spongepowered.asm.mixin.Mixin(net.minecraft.client.gui.screens.TitleScreen.class)
                        public abstract class TitleScreenMixin {
                            @org.spongepowered.asm.mixin.injection.Inject(method = "init") private void onInit() { }
                        }
                        """));
        apiMod = TestCompiler.compile(Files.createDirectory(temp.resolve("apiMod")), List.of(stubs), Map.of(
                "com.example.ExampleMod", """
                        package com.example;
                        public class ExampleMod implements sh.pustka.quench.api.ModInitializer {
                            // Looks like one of Minecraft's classes, but a string doesn't use it
                            static final String NAME = "net/minecraft/world/level/block/Block";
                            public void onInitialize() { }
                        }
                        """,
                "com.example.ExampleClient", """
                        package com.example;
                        public class ExampleClient implements sh.pustka.quench.api.ClientModInitializer { public void onInitializeClient() { } }
                        """));
        quench = TestCompiler.compile(Files.createDirectory(temp.resolve("quench")), List.of(), Map.of(
                "sh.pustka.quench.launch.mod.ModLoadingException", """
                        package sh.pustka.quench.launch.mod;
                        public final class ModLoadingException extends Exception {
                            private final java.util.List<String> problems;
                            public ModLoadingException(java.util.List<String> problems) { this.problems = problems; }
                            public java.util.List<String> problems() { return problems; }
                        }
                        """,
                "sh.pustka.quench.launch.mod.ModMetadata", """
                        package sh.pustka.quench.launch.mod;
                        public final class ModMetadata {
                            public static ModMetadata parse(String json, String source) throws ModLoadingException {
                                if (json.contains("\\"bad\\"")) {
                                    throw new ModLoadingException(java.util.List.of(source + ": quench.mod.json: unknown field \\"bad\\""));
                                }
                                return new ModMetadata();
                            }
                        }
                        """));
    }

    private static JsonObject run(String modJson, List<Path> quenchClasspath, Path output) throws Exception {
        return run(modJson, quenchClasspath, output, mod);
    }

    private static JsonObject run(String modJson, List<Path> quenchClasspath, Path output, Path classes) throws Exception {
        Path resources = Files.createTempDirectory(temp, "resources");
        Files.writeString(resources.resolve("quench.mod.json"), modJson);
        Files.writeString(resources.resolve("examplemod.mixins.json"), """
                {"package": "com.example.mixin", "client": ["TitleScreenMixin"]}
                """);
        JsonObject request = new JsonObject();
        request.addProperty("modJson", resources.resolve("quench.mod.json").toString());
        request.addProperty("resourcesDir", resources.toString());
        request.addProperty("output", output.toString());
        request.add("classesDirs", array(List.of(classes)));
        request.add("classpath", array(List.of(stubs)));
        request.add("quenchClasspath", array(quenchClasspath));
        request.addProperty("generateEntrypoints", true);
        request.addProperty("minecraftVersion", "26.3");
        request.addProperty("source", "example-mod");
        return JsonParser.parseString(ModChecks.run(request.toString())).getAsJsonObject();
    }

    private static JsonArray array(List<Path> paths) {
        JsonArray array = new JsonArray();
        paths.forEach(path -> array.add(path.toString()));
        return array;
    }

    @Test
    void writesTheModJsonWithEveryEntrypoint() throws Exception {
        Path output = temp.resolve("out1/quench.mod.json");
        JsonObject result = run("""
                {"schema": 1, "id": "examplemod", "version": "1.0.0",
                 "entrypoints": {"main": ["com.example.ExampleMod"]}, "mixins": ["examplemod.mixins.json"]}
                """, List.of(quench), output);

        assertEquals(0, result.getAsJsonArray("errors").size(), result::toString);
        assertEquals("[\"com.example.ExampleClient\"]", result.getAsJsonObject("added").get("client").toString());
        JsonObject written = JsonParser.parseString(Files.readString(output)).getAsJsonObject();
        assertEquals("{\"main\":[\"com.example.ExampleMod\"],\"client\":[\"com.example.ExampleClient\"]}", written.get("entrypoints").toString());
        // The author's own fields keep their order, and Tongs' own come last
        assertEquals(List.of("schema", "id", "version", "entrypoints", "mixins", "versionLocked"), List.copyOf(written.keySet()));
    }

    @Test
    void aCompleteModJsonGoesInExactlyAsWritten() throws Exception {
        String json = """
                {
                  "schema": 1, "id": "examplemod", "version": "1.0.0",
                  "entrypoints": {"main": ["com.example.ExampleMod"], "client": ["com.example.ExampleClient"]}
                }
                """;
        Path output = temp.resolve("out2/quench.mod.json");
        JsonObject result = run(json, List.of(quench), output, apiMod);

        assertEquals(0, result.getAsJsonArray("errors").size(), result::toString);
        assertEquals(json, Files.readString(output));
        assertFalse(result.has("versionLocked"), "a mod that uses only Quench's API isn't tied to a Minecraft version");
    }

    @Test
    void modsWithMixinsAreTiedToTheirMinecraftVersion() throws Exception {
        Path output = temp.resolve("out5/quench.mod.json");
        JsonObject result = run("""
                {"schema": 1, "id": "examplemod", "version": "1.0.0", "mixins": ["examplemod.mixins.json"]}
                """, List.of(quench), output);

        assertEquals("it has Mixins", result.get("versionLocked").getAsString());
        assertEquals("26.3", JsonParser.parseString(Files.readString(output)).getAsJsonObject().get("versionLocked").getAsString());
    }

    @Test
    void modsThatUseMinecraftsClassesAreTiedToItsVersion() throws Exception {
        Path output = temp.resolve("out6/quench.mod.json");
        // No Mixin config listed: the Mixin class still uses Minecraft's TitleScreen
        JsonObject result = run("""
                {"schema": 1, "id": "examplemod", "version": "1.0.0", "versionLocked": "26.1"}
                """, List.of(quench), output);

        assertEquals("com.example.mixin.TitleScreenMixin uses net.minecraft.client.gui.screens.TitleScreen",
                result.get("versionLocked").getAsString());
        assertEquals("26.3", JsonParser.parseString(Files.readString(output)).getAsJsonObject().get("versionLocked").getAsString(),
                "Tongs writes the version it builds against, whatever the file said");
    }

    @Test
    void aStaleVersionLockIsDroppedFromApiOnlyMods() throws Exception {
        Path output = temp.resolve("out7/quench.mod.json");
        JsonObject result = run("""
                {"schema": 1, "id": "examplemod", "version": "1.0.0", "versionLocked": "26.3"}
                """, List.of(quench), output, apiMod);

        assertFalse(result.has("versionLocked"));
        assertFalse(JsonParser.parseString(Files.readString(output)).getAsJsonObject().has("versionLocked"));
    }

    @Test
    void quenchsOwnParserDecidesWhatsValid() throws Exception {
        Path output = temp.resolve("out3/quench.mod.json");
        Files.createDirectories(output.getParent());
        Files.writeString(output, "left over from the last build");
        JsonObject result = run("""
                {"schema": 1, "id": "examplemod", "version": "1.0.0", "bad": true}
                """, List.of(quench), output);

        assertEquals("[\"example-mod: quench.mod.json: unknown field \\\"bad\\\"\"]", result.getAsJsonArray("errors").toString());
        assertFalse(Files.exists(output), "a failed check leaves no quench.mod.json behind");
    }

    @Test
    void withoutQuenchsParserTheRestIsStillChecked() throws Exception {
        Path output = temp.resolve("out4/quench.mod.json");
        JsonObject result = run("""
                {"schema": 1, "id": "examplemod", "version": "1.0.0", "entrypoints": {"main": ["com.example.Missing"]}}
                """, List.of(), output);

        assertTrue(result.getAsJsonArray("warnings").toString().contains("can't check quench.mod.json at build time"), result::toString);
        assertTrue(result.getAsJsonArray("errors").toString().contains("com.example.Missing isn't a class"), result::toString);
    }
}
