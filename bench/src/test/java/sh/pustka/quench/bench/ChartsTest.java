package sh.pustka.quench.bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

class ChartsTest {
    @TempDir
    Path folder;

    @Test
    void drawsASessionsRunsPhasesAndOrder() throws Exception {
        JsonArray runs = new JsonArray();
        int sequence = 0;
        for (int i = 1; i <= 3; i++) {
            runs.add(startup("quench-client", "client", i, ++sequence, 4400 + 100 * i));
            runs.add(i == 2 ? failed("fabric-client", "client", i, ++sequence) : startup("fabric-client", "client", i, ++sequence, 8600 + 50 * i));
            runs.add(server("quench-server", i, ++sequence, 3800 + 20 * i));
        }
        Path results = write(runs, sessionWithOrder("quench-client", "fabric-client", "quench-server"));

        List<Charts.Chart> charts = Charts.session(results, folder.resolve("charts"));

        assertEquals(List.of("runs.svg", "phases.svg", "order.svg"), charts.stream().map(chart -> chart.file().getFileName().toString()).toList());
        for (Charts.Chart chart : charts) {
            assertEquals("svg", parse(chart.file()).getDocumentElement().getLocalName());
        }
        String dots = Files.readString(folder.resolve("charts/runs.svg"));
        assertTrue(dots.contains(">fabric-client · 1 failed<"), "the failed run is counted on its row");
        assertTrue(dots.contains(">4.60 s<"), "the median of 4.5, 4.6 and 4.7 s");
        assertTrue(dots.contains("prefers-color-scheme:dark"), "the charts follow the viewer's light or dark setting");
        assertTrue(dots.contains("Started 2026-11-27 19:27 UTC, built from c58c611"), "a full commit hash is shortened");
        String phases = Files.readString(folder.resolve("charts/phases.svg"));
        assertTrue(phases.contains(">Client<") && phases.contains(">Server<"), "client and server phases get a panel each");
        assertTrue(phases.contains("Fade-out to title") && phases.contains("initServer → Done"));
        assertTrue(Files.readString(folder.resolve("charts/order.svg")).contains("(launch 4)"));
    }

    @Test
    void drawsWorldSessionsWithoutStartupPhases() throws Exception {
        Files.createDirectories(folder.resolve("charts"));
        Files.writeString(folder.resolve("charts/phases.svg"), "<svg/>");
        JsonArray runs = new JsonArray();
        for (int i = 1; i <= 3; i++) {
            JsonObject run = startup("quench-client", "client", i, i, 7000 + 10 * i);
            JsonObject values = run.getAsJsonObject("values");
            values.addProperty("worldJoinMs", 6500 + 10 * i);
            values.addProperty("msptAvg", 2.5 + i / 10.0);
            values.addProperty("fps", 880);
            runs.add(run);
        }

        List<Charts.Chart> charts = Charts.session(write(runs, null), folder.resolve("charts"));

        assertEquals(List.of("Every run, by profile", "Milliseconds per tick in launch order"), charts.stream().map(Charts.Chart::title).toList());
        assertFalse(Files.exists(folder.resolve("charts/phases.svg")), "an earlier session's phases chart doesn't stay behind");
        assertTrue(Files.readString(folder.resolve("charts/runs.svg")).contains(">Start → in the world<"));
    }

    @Test
    void scalesHaveRoundTicks() {
        Charts.Scale around = Charts.Scale.around(4.53, 13.97, 0, 100, false);
        assertEquals(List.of(2.5, 5.0, 7.5, 10.0, 12.5, 15.0), around.ticks());
        assertEquals(1, around.places());
        assertEquals(List.of(0.0, 5.0, 10.0, 15.0), Charts.Scale.fromZero(13.26, 0, 100).ticks());
        assertEquals(List.of(0.0, 100.0, 200.0, 300.0, 400.0), Charts.Scale.fromZero(331.5, 0, 100).ticks());
        assertEquals(List.of(0.0, 5.0, 10.0, 15.0, 20.0, 25.0), Charts.Scale.around(3, 22, 0, 100, true).ticks(), "launch numbers count in whole steps");
        assertEquals("2.5 s", Charts.START.tick(2.5, 1));
        assertEquals("10 s", Charts.START.tick(10, 1));
    }

    @Test
    void namesWithNumbersSortByValue() {
        List<String> names = new ArrayList<>(List.of("fabric200-client", "fabric-client", "fabric50-client"));
        names.sort(Charts::natural);
        assertEquals(List.of("fabric-client", "fabric50-client", "fabric200-client"), names);
    }

    @Test
    void escapesTextInMarkup() throws Exception {
        JsonArray runs = new JsonArray();
        runs.add(startup("a<b&\"c\"-client", "client", 1, 1, 4500));

        List<Charts.Chart> charts = Charts.session(write(runs, null), folder.resolve("charts"));

        for (Charts.Chart chart : charts) {
            assertTrue(parse(chart.file()).getDocumentElement().getTextContent().contains("a<b&\"c\"-client"));
        }
    }

    private static JsonObject startup(String profile, String side, int index, int sequence, double startToMark) {
        JsonObject run = run(profile, side, index, sequence);
        JsonObject values = new JsonObject();
        values.addProperty("startToMarkMs", startToMark);
        values.addProperty("cpuTimeMs", startToMark * 4);
        values.addProperty("liveHeapBytes", 150 * 1024 * 1024 + index * 1024 * 1024);
        values.addProperty("nonHeapUsedBytes", 150 * 1024 * 1024);
        values.addProperty("loadedClasses", 25000);
        JsonObject phases = new JsonObject();
        phases.addProperty("main", startToMark * 0.13);
        phases.addProperty("reloadStart", startToMark * 0.74);
        phases.addProperty("reloadDone", startToMark * 0.92);
        values.add("phases", phases);
        run.add("values", values);
        return run;
    }

    private static JsonObject server(String profile, int index, int sequence, double startToMark) {
        JsonObject run = startup(profile, "server", index, sequence, startToMark);
        JsonObject phases = new JsonObject();
        phases.addProperty("main", startToMark * 0.15);
        phases.addProperty("initServer", startToMark * 0.6);
        run.getAsJsonObject("values").add("phases", phases);
        return run;
    }

    private static JsonObject failed(String profile, String side, int index, int sequence) {
        JsonObject run = run(profile, side, index, sequence);
        run.addProperty("failure", "ended on PauseScreen instead of in the world");
        return run;
    }

    private static JsonObject run(String profile, String side, int index, int sequence) {
        JsonObject run = new JsonObject();
        run.addProperty("profile", profile);
        run.addProperty("side", side);
        run.addProperty("run", index);
        run.addProperty("sequence", sequence);
        return run;
    }

    private static JsonObject sessionWithOrder(String... profiles) {
        JsonObject session = new JsonObject();
        session.addProperty("startedAt", "2026-11-27T19:27:57.071Z");
        session.addProperty("revision", "c58c6119f7e8d5a1b2c3d4e5f60718293a4b5c6d");
        JsonObject launched = new JsonObject();
        for (String profile : profiles) {
            launched.add(profile, new JsonObject());
        }
        session.add("profiles", launched);
        return session;
    }

    private Path write(JsonArray runs, JsonObject session) throws IOException {
        JsonObject root = new JsonObject();
        root.addProperty("minecraft", "26.3");
        root.addProperty("java", "25.0.1");
        root.addProperty("machine", "Test CPU, 16 threads, 32 GB RAM, Windows 11 10.0");
        if (session != null) {
            root.add("session", session);
        }
        root.add("runs", runs);
        Path file = folder.resolve("results.json");
        Files.writeString(file, root.toString());
        return file;
    }

    private static Document parse(Path file) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return factory.newDocumentBuilder().parse(file.toFile());
    }
}
