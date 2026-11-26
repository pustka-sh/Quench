package sh.pustka.tongs.worker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonArray;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ListenersTest {
    @TempDir
    static Path temp;
    static Path api;
    static Path mod;

    /** Stand-ins for Quench's event API, with the same names and retention. */
    private static final Map<String, String> EVENTS = Map.of(
            "sh.pustka.quench.api.event.Priority", """
                    package sh.pustka.quench.api.event;
                    public enum Priority { EARLIEST, EARLY, NORMAL, LATE, LATEST }
                    """,
            "sh.pustka.quench.api.event.Listen", """
                    package sh.pustka.quench.api.event;
                    @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.CLASS)
                    public @interface Listen { Priority priority() default Priority.NORMAL; boolean receiveCancelled() default false; }
                    """,
            "sh.pustka.quench.api.event.Event", "package sh.pustka.quench.api.event; public interface Event { }",
            "sh.pustka.quench.api.event.Cancellable", "package sh.pustka.quench.api.event; public interface Cancellable extends Event { void cancel(); }",
            "sh.pustka.quench.api.event.server.ServerTickEvent", """
                    package sh.pustka.quench.api.event.server;
                    public interface ServerTickEvent extends sh.pustka.quench.api.event.Event {
                        interface Start extends ServerTickEvent { }
                        interface End extends ServerTickEvent { }
                    }
                    """,
            "sh.pustka.quench.api.event.player.BlockBreakEvent",
            "package sh.pustka.quench.api.event.player; public interface BlockBreakEvent extends sh.pustka.quench.api.event.Cancellable { }",
            "sh.pustka.quench.api.event.client.ClientTickEvent", """
                    package sh.pustka.quench.api.event.client;
                    public interface ClientTickEvent extends sh.pustka.quench.api.event.Event { interface End extends ClientTickEvent { } }
                    """);

    @BeforeAll
    static void compile() throws IOException {
        api = TestCompiler.compile(Files.createDirectory(temp.resolve("api")), List.of(), EVENTS);
        mod = TestCompiler.compile(Files.createDirectory(temp.resolve("mod")), List.of(api), Map.of(
                "com.example.Listeners", """
                        package com.example;
                        import sh.pustka.quench.api.event.*;
                        import sh.pustka.quench.api.event.server.ServerTickEvent;
                        import sh.pustka.quench.api.event.player.BlockBreakEvent;
                        public final class Listeners {
                            @Listen static void onTick(ServerTickEvent.End event) { }
                            @Listen(priority = Priority.EARLY, receiveCancelled = true) private static void onBreak(BlockBreakEvent event) { }
                            static void notAListener(ServerTickEvent.End event) { }
                        }
                        """,
                "com.example.ClientListeners", """
                        package com.example;
                        public final class ClientListeners {
                            @sh.pustka.quench.api.event.Listen static void onClientTick(sh.pustka.quench.api.event.client.ClientTickEvent.End event) { }
                        }
                        """,
                "com.example.Broken", """
                        package com.example;
                        import sh.pustka.quench.api.event.Listen;
                        public final class Broken {
                            @Listen void notStatic(sh.pustka.quench.api.event.server.ServerTickEvent.End event) { }
                            @Listen static void twoParameters(sh.pustka.quench.api.event.server.ServerTickEvent.End a, String b) { }
                            @Listen static void notAnEvent(String text) { }
                            @Listen(receiveCancelled = true) static void tickNeverCancels(sh.pustka.quench.api.event.server.ServerTickEvent.Start e) { }
                        }
                        """));
    }

    private static JsonArray index(List<String> declared, String environment, Report report, boolean withBroken) throws IOException {
        Path classes = mod;
        if (!withBroken) {
            classes = Files.createTempDirectory(temp, "good");
            Path from = mod.resolve("com/example");
            Path to = Files.createDirectories(classes.resolve("com/example"));
            for (String name : List.of("Listeners.class", "ClientListeners.class")) {
                Files.copy(from.resolve(name), to.resolve(name));
            }
        }
        try (ClassIndex index = new ClassIndex(List.of(classes), List.of(api))) {
            return Listeners.index(declared, environment, index, report);
        }
    }

    @Test
    void indexesEveryListenerWithItsEventAndPriority() throws IOException {
        Report report = new Report();
        JsonArray index = index(List.of(), "*", report, false);

        assertEquals(List.of(), report.errors);
        assertEquals("""
                [{"method":"com.example.ClientListeners.onClientTick","event":"sh.pustka.quench.api.event.client.ClientTickEvent$End"},\
                {"method":"com.example.Listeners.onTick","event":"sh.pustka.quench.api.event.server.ServerTickEvent$End"},\
                {"method":"com.example.Listeners.onBreak","event":"sh.pustka.quench.api.event.player.BlockBreakEvent",\
                "priority":"early","receiveCancelled":true}]""", index.toString());
    }

    @Test
    void aServerOnlyModLeavesOutClientListeners() throws IOException {
        Report report = new Report();
        JsonArray index = index(List.of(), "server", report, false);

        assertEquals(2, index.size());
        assertTrue(report.warnings.getFirst().contains("onClientTick listens to a client event"), report.warnings::toString);
    }

    @Test
    void listenersQuenchCouldntCallAreErrors() throws IOException {
        Report report = new Report();
        index(List.of(), "*", report, true);

        assertEquals(List.of(
                "com.example.Broken.notStatic has @Listen but isn't static; Quench calls listeners without an object, so make it static",
                "com.example.Broken.twoParameters has @Listen, so it must take one parameter, the event it listens to, and return nothing",
                "com.example.Broken.notAnEvent listens to java.lang.String, which isn't one of Quench's events"), report.errors);
        assertEquals(List.of("com.example.Broken.tickNeverCancels asks for cancelled events, but "
                + "sh.pustka.quench.api.event.server.ServerTickEvent$Start can't be cancelled"), report.warnings);
    }

    @Test
    void listedClassesMustExistAndHaveListeners() throws IOException {
        Report report = new Report();
        index(List.of("com.example.Missing", "com.example.Listeners"), "*", report, false);

        assertEquals(List.of("quench.mod.json: the listener class com.example.Missing isn't a class in this mod or on its classpath"), report.errors);
    }
}
