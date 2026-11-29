package sh.pustka.quench.bench;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class VariantsTest {
    private static LaunchSpec spec(String side) {
        return new LaunchSpec(side, "java", List.of("-Xmx4G", "-XX:+UseZGC"), List.of("game.jar"), "Main", List.of("nogui"), "run/" + side);
    }

    @Test
    void eachVariantRunsEveryProfileAgainWithItsFlagsLast() {
        Map<String, LaunchSpec> profiles = new LinkedHashMap<>();
        profiles.put("quench-client", spec("client"));
        profiles.put("quench-server", spec("server"));
        Map<String, List<String>> variants = new LinkedHashMap<>();
        variants.put("g1", List.of("-XX:-UseZGC", "-XX:+UseG1GC"));
        variants.put("cds", List.of("-XX:+AutoCreateSharedArchive", "-XX:SharedArchiveFile=cds/{profile}.jsa"));

        Harness.withVariants(profiles, variants);

        assertEquals(List.of("quench-client", "quench+g1-client", "quench+cds-client", "quench-server", "quench+g1-server", "quench+cds-server"),
                List.copyOf(profiles.keySet()));
        LaunchSpec g1 = profiles.get("quench+g1-client");
        assertEquals(List.of("-Xmx4G", "-XX:+UseZGC", "-XX:-UseZGC", "-XX:+UseG1GC"), g1.jvmArgs());
        assertEquals("run/client", g1.workingDir(), "a variant runs from its profile's own game directory");
        assertEquals("-XX:SharedArchiveFile=cds/quench+cds-server.jsa", profiles.get("quench+cds-server").jvmArgs().getLast());
        assertEquals(List.of("-Xmx4G", "-XX:+UseZGC"), profiles.get("quench-client").jvmArgs());
    }

    @Test
    void theReportComparesEachVariantWithItsProfile() {
        Map<String, LaunchSpec> profiles = new LinkedHashMap<>();
        profiles.put("quench-mods-client", spec("client"));
        Harness.withVariants(profiles, Map.of("nopretouch", List.of("-XX:-AlwaysPreTouch")));

        List<String[]> comparisons = Report.comparisons(profiles);

        String[] last = comparisons.getLast();
        assertEquals(List.of("quench-mods+nopretouch", "quench-mods"), List.of(last));
    }
}
