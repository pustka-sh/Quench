package sh.pustka.quench.impl.profile;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import sh.pustka.quench.impl.share.Interners;

class ProfileReportTest {
    private static final Map<String, String> NAMES = Map.of("examplemod", "Example Mod", "slowmod", "Slow Mod", "idlemod", "Idle Mod");

    @Test
    void reportsEachModPerTickAndPerFrameTheMostFirst() {
        ProfileReport.Data data = new ProfileReport.Data(10.0, 200, 3.42, 1000,
                Map.of(new ProfileReport.ListenerKey("examplemod", "com.example.Listeners.onTick", false), 2_000_000L,
                        new ProfileReport.ListenerKey("slowmod", "com.slow.Listeners.onTick", false), 40_000_000L,
                        new ProfileReport.ListenerKey("slowmod", "com.slow.Listeners.onBreak", false), 1_000_000L,
                        new ProfileReport.ListenerKey("idlemod", "com.idle.Listeners.onJoin", false), 0L,
                        new ProfileReport.ListenerKey("examplemod", "com.example.Listeners.onHud", true), 5_000_000L),
                Map.of(new ProfileReport.BehaviorKey("examplemod", false), 1_000_000L,
                        new ProfileReport.BehaviorKey("examplemod", true), 2_000_000L),
                Map.of("slowmod", 12_300_000L),
                Map.of("Server thread", Map.of("slowmod", 60L, "quench", 2L, "minecraft", 938L),
                        "Render thread", Map.of("examplemod", 10L, "minecraft", 990L)),
                NAMES,
                List.of(new Interners.Report("examplemod", "weak", 10, 5), new Interners.Report("quench", "weak", 3, 1)));

        assertEquals(List.of(
                "Quench profile: 10.0 s, 200 server ticks taking 3.42 ms each on average",
                "Server thread, per tick, the most first, from 1000 samples:",
                "  Minecraft and Java: 93.8% of samples",
                "  Slow Mod (slowmod): 0.205 ms in listeners; 6.0% of samples",
                "    its slowest listener: com.slow.Listeners.onTick, 0.200 ms per tick",
                "  Quench: 0.2% of samples",
                "  Example Mod (examplemod): 0.010 ms in listeners, 0.005 ms in blocks and items; 0.0% of samples",
                "    its slowest listener: com.example.Listeners.onTick, 0.010 ms per tick",
                "  and 1 more mod, with nothing measured",
                "Render thread, per frame over about 1000 frames, from 1000 samples:",
                "  Minecraft and Java: 99.0% of samples",
                "  Example Mod (examplemod): 0.005 ms in listeners, 0.002 ms in blocks and items; 1.0% of samples",
                "    its slowest listener: com.example.Listeners.onHud, 0.005 ms per frame",
                "Worker threads, in all: Slow Mod (slowmod) 12.3 ms",
                "Shared data: Example Mod (examplemod) keeps 10 values in 1 interner, and saved 5 copies"), ProfileReport.lines(data));
    }

    @Test
    void withoutSamplingItSaysSo() {
        ProfileReport.Data data = new ProfileReport.Data(5.0, 100, 2.0, 0,
                Map.of(new ProfileReport.ListenerKey("examplemod", "com.example.Listeners.onTick", false), 1_000_000L),
                Map.of(), Map.of(), Map.of(), NAMES, List.of());

        assertEquals(List.of(
                "Quench profile: 5.0 s, 100 server ticks taking 2.00 ms each on average",
                "Java Flight Recorder wasn't available, so only what Quench calls was timed",
                "Server thread, per tick, the most first:",
                "  Example Mod (examplemod): 0.010 ms in listeners",
                "    its slowest listener: com.example.Listeners.onTick, 0.010 ms per tick"), ProfileReport.lines(data));
    }

    /** A short session on an idle server may catch its thread in Java code not once. */
    @Test
    void aThreadWithNoSamplesGetsNoShares() {
        ProfileReport.Data data = new ProfileReport.Data(1.0, 20, 0.5, 0,
                Map.of(new ProfileReport.ListenerKey("examplemod", "com.example.Listeners.onTick", false), 100_000L),
                Map.of(), Map.of(), Map.of("Server thread", Map.of(), "Render thread", Map.of()), NAMES, List.of());

        assertEquals(List.of(
                "Quench profile: 1.0 s, 20 server ticks taking 0.50 ms each on average",
                "Server thread, per tick, the most first, from 0 samples:",
                "  Example Mod (examplemod): 0.005 ms in listeners",
                "    its slowest listener: com.example.Listeners.onTick, 0.005 ms per tick"), ProfileReport.lines(data));
    }
}
