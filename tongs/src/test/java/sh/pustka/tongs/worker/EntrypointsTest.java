package sh.pustka.tongs.worker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EntrypointsTest {
    @TempDir
    static Path temp;
    static Path stubs;
    static Path mod;

    @BeforeAll
    static void compileMod() throws IOException {
        stubs = TestCompiler.compile(Files.createDirectory(temp.resolve("stubs")), List.of(), TestCompiler.STUBS);
        mod = TestCompiler.compile(Files.createDirectory(temp.resolve("mod")), List.of(stubs), Map.of(
                "com.example.Declared", """
                        package com.example;
                        public class Declared implements sh.pustka.quench.api.ModInitializer { public void onInitialize() { } }
                        """,
                "com.example.Found", """
                        package com.example;
                        public class Found implements sh.pustka.quench.api.ModInitializer { public void onInitialize() { } }
                        """,
                "com.example.Base", """
                        package com.example;
                        public abstract class Base implements sh.pustka.quench.api.ClientModInitializer { }
                        """,
                "com.example.FoundThroughBase", """
                        package com.example;
                        public class FoundThroughBase extends Base { public void onInitializeClient() { } }
                        """,
                "com.example.Server", """
                        package com.example;
                        public class Server implements sh.pustka.quench.api.DedicatedServerModInitializer { public void onInitializeServer() { } }
                        """,
                "com.example.Hidden", """
                        package com.example;
                        class Hidden implements sh.pustka.quench.api.ModInitializer { public void onInitialize() { } }
                        """,
                "com.example.NeedsArgument", """
                        package com.example;
                        public class NeedsArgument implements sh.pustka.quench.api.ModInitializer {
                            public NeedsArgument(String name) { }
                            public void onInitialize() { }
                        }
                        """,
                "com.example.NotAnInitializer", """
                        package com.example;
                        public class NotAnInitializer { }
                        """,
                "com.example.Outer", """
                        package com.example;
                        public class Outer {
                            public static class Inner implements sh.pustka.quench.api.ModInitializer { public void onInitialize() { } }
                        }
                        """));
    }

    private record Indexed(Map<String, List<String>> all, Map<String, List<String>> added, Report report) {
    }

    private static Indexed index(Map<String, List<String>> declared, String environment, boolean generate) throws IOException {
        Report report = new Report();
        Map<String, List<String>> added = new LinkedHashMap<>();
        try (ClassIndex classes = new ClassIndex(List.of(mod), List.of(stubs))) {
            return new Indexed(Entrypoints.index(declared, environment, classes, generate, report, added), added, report);
        }
    }

    @Test
    void undeclaredInitializersAreAddedAfterTheDeclaredOnes() throws IOException {
        Indexed indexed = index(Map.of("main", List.of("com.example.Declared")), "*", true);

        assertEquals(List.of("com.example.Declared", "com.example.Found", "com.example.Outer$Inner"), indexed.all().get("main"));
        assertEquals(List.of("com.example.FoundThroughBase"), indexed.all().get("client"));
        assertEquals(List.of("com.example.Server"), indexed.all().get("server"));
        assertEquals(List.of("com.example.Found", "com.example.Outer$Inner"), indexed.added().get("main"));
        assertTrue(indexed.report().errors.isEmpty(), indexed.report().errors::toString);
    }

    @Test
    void initializersQuenchCantCreateAreLeftOutWithAWarning() throws IOException {
        Indexed indexed = index(Map.of(), "*", true);

        assertTrue(!indexed.all().get("main").contains("com.example.Hidden") && !indexed.all().get("main").contains("com.example.NeedsArgument"));
        assertTrue(indexed.report().warnings.stream().anyMatch(w -> w.startsWith("com.example.Hidden implements ModInitializer but isn't a public class")));
        assertTrue(indexed.report().warnings.stream().anyMatch(w -> w.startsWith("com.example.NeedsArgument implements ModInitializer")));
    }

    @Test
    void nothingIsAddedWhenGeneratingIsOff() throws IOException {
        Indexed indexed = index(Map.of("main", List.of("com.example.Declared")), "*", false);

        assertEquals(Map.of("main", List.of("com.example.Declared")), indexed.all());
        assertTrue(indexed.added().isEmpty());
    }

    @Test
    void initializersForTheOtherSideAreNotAdded() throws IOException {
        Indexed indexed = index(Map.of(), "server", true);

        assertEquals(null, indexed.all().get("client"));
        assertEquals(List.of("com.example.Server"), indexed.all().get("server"));
        assertTrue(indexed.report().warnings.stream().anyMatch(w -> w.startsWith("com.example.FoundThroughBase implements ClientModInitializer, but the mod's environment is \"server\"")));
    }

    @Test
    void declaredEntrypointsAreCheckedTheWayQuenchLoadsThem() throws IOException {
        Indexed indexed = index(Map.of(
                "main", List.of("com.example.Missing", "com.example.NotAnInitializer", "com.example.Hidden", "com.example.Base", "com.example.Outer.Inner"),
                "client", List.of("com.example.Found")), "*", true);
        List<String> errors = indexed.report().errors;

        assertTrue(errors.contains("quench.mod.json: the main entrypoint com.example.Missing isn't a class in this mod or on its classpath"), errors::toString);
        assertTrue(errors.contains("quench.mod.json: the main entrypoint com.example.NotAnInitializer doesn't implement sh.pustka.quench.api.ModInitializer"), errors::toString);
        assertTrue(errors.contains("quench.mod.json: the main entrypoint com.example.Hidden needs to be a public class with a public constructor that takes no arguments, so Quench can create it"), errors::toString);
        assertTrue(errors.contains("quench.mod.json: the main entrypoint com.example.Base is abstract, so Quench can't create it"), errors::toString);
        assertTrue(errors.contains("quench.mod.json: the main entrypoint com.example.Outer.Inner isn't a class in this mod or on its classpath; "
                + "nested classes are written with $, as in com.example.Outer$Inner"), errors::toString);
        assertTrue(errors.contains("quench.mod.json: the client entrypoint com.example.Found doesn't implement sh.pustka.quench.api.ClientModInitializer"), errors::toString);
    }

    @Test
    void entrypointsForTheOtherSideAreReported() throws IOException {
        Indexed indexed = index(Map.of("client", List.of("com.example.FoundThroughBase")), "server", false);

        assertTrue(indexed.report().warnings.contains("quench.mod.json: the mod's environment is \"server\", so its client entrypoints never run"),
                indexed.report().warnings::toString);
    }
}
