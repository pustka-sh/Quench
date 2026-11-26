package sh.pustka.tongs.worker;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ContentChecksTest {
    @TempDir
    static Path temp;
    static Path api;
    static Path mod;
    /** A stand-in for Quench's content parser, which rejects a field named "bad". */
    static Path quench;

    @BeforeAll
    static void compile() throws IOException {
        api = TestCompiler.compile(Files.createDirectory(temp.resolve("api")), List.of(), Map.of(
                "sh.pustka.quench.api.content.BlockBehavior", "package sh.pustka.quench.api.content; public interface BlockBehavior { }",
                "sh.pustka.quench.api.content.ItemBehavior", "package sh.pustka.quench.api.content; public interface ItemBehavior { }"));
        mod = TestCompiler.compile(Files.createDirectory(temp.resolve("mod")), List.of(api), Map.of(
                "com.example.Lamp", "package com.example; public class Lamp implements sh.pustka.quench.api.content.BlockBehavior { }",
                "com.example.Wand", "package com.example; public class Wand implements sh.pustka.quench.api.content.ItemBehavior { }",
                "com.example.NotABehavior", "package com.example; public class NotABehavior { }",
                "com.example.Hidden", """
                        package com.example;
                        public class Hidden implements sh.pustka.quench.api.content.BlockBehavior { private Hidden() { } }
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
                "sh.pustka.quench.launch.mod.ContentFile", """
                        package sh.pustka.quench.launch.mod;
                        public final class ContentFile {
                            public static ContentFile parse(String json, String source) throws ModLoadingException {
                                if (json.contains("\\"bad\\"")) {
                                    throw new ModLoadingException(java.util.List.of(source + ": unknown field \\"bad\\""));
                                }
                                return new ContentFile();
                            }
                        }
                        """));
    }

    private static Report check(String content, String... assets) throws Exception {
        Path resources = Files.createTempDirectory(temp, "resources");
        if (content != null) {
            Files.writeString(resources.resolve("examplemod.content.json"), content);
        }
        for (String asset : assets) {
            Path file = resources.resolve(asset);
            Files.createDirectories(file.getParent());
            Files.writeString(file, "{}");
        }
        Report report = new Report();
        try (ClassIndex classes = new ClassIndex(List.of(mod), List.of(api))) {
            ContentChecks.check(List.of("examplemod.content.json"), "examplemod", resources, List.of(quench), classes, report);
        }
        return report;
    }

    @Test
    void contentWithItsAssetsPasses() throws Exception {
        Report report = check("""
                {"blocks": {"lamp": {"behavior": "com.example.Lamp"}, "dust": {"item": false}},
                 "items": {"wand": {"behavior": "com.example.Wand"}}}""",
                "assets/examplemod/blockstates/lamp.json", "assets/examplemod/items/lamp.json", "assets/examplemod/blockstates/dust.json",
                "assets/examplemod/items/wand.json");

        assertEquals(List.of(), report.errors);
        assertEquals(List.of(), report.warnings);
    }

    @Test
    void blocksAndItemsWithoutTheirAssetsAreWarnedAbout() throws Exception {
        Report report = check("{\"blocks\": {\"lamp\": {}}, \"items\": {\"wand\": {}}}");

        assertEquals(List.of(
                "examplemod.content.json: block lamp has no assets/examplemod/blockstates/lamp.json, so it shows as a missing model",
                "examplemod.content.json: block lamp's item has no assets/examplemod/items/lamp.json, so it shows as a missing model",
                "examplemod.content.json: item wand has no assets/examplemod/items/wand.json, so it shows as a missing model"), report.warnings);
    }

    @Test
    void behaviorsMustBeClassesQuenchCanMake() throws Exception {
        Report report = check("""
                {"blocks": {"a": {"behavior": "com.example.Missing", "item": false}, "b": {"behavior": "com.example.NotABehavior", "item": false},
                            "c": {"behavior": "com.example.Hidden", "item": false}, "d": {"behavior": "com.example.Wand", "item": false}}}""",
                "assets/examplemod/blockstates/a.json", "assets/examplemod/blockstates/b.json", "assets/examplemod/blockstates/c.json",
                "assets/examplemod/blockstates/d.json");

        assertEquals(List.of(
                "examplemod.content.json: block a: its behavior com.example.Missing isn't a class in this mod or on its classpath",
                "examplemod.content.json: block b: its behavior com.example.NotABehavior doesn't implement BlockBehavior",
                "examplemod.content.json: block c: its behavior com.example.Hidden needs to be a public class with a public constructor that "
                        + "takes no arguments, so Quench can make it",
                "examplemod.content.json: block d: its behavior com.example.Wand doesn't implement BlockBehavior"), report.errors);
    }

    @Test
    void quenchsOwnParserDecidesWhatsValid() throws Exception {
        assertEquals(List.of("examplemod.content.json: unknown field \"bad\""), check("{\"bad\": 1}").errors);
        assertEquals(List.of("quench.mod.json names the content file examplemod.content.json, which isn't in the mod's resources"),
                check(null).errors);
    }
}
