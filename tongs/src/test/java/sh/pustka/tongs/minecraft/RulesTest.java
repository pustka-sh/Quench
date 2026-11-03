package sh.pustka.tongs.minecraft;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

class RulesTest {
    private static final Platform WINDOWS_11 = Platform.of("windows", "x86_64", "10.0.26200");
    private static final Platform LINUX = Platform.of("linux", "x86_64", "6.8.0");

    private static JsonArray rules(String json) {
        return JsonParser.parseString(json).getAsJsonArray();
    }

    @Test
    void noRulesAllowEverything() {
        assertTrue(Rules.allows(null, LINUX, Map.of()));
        assertTrue(Rules.allows(new JsonArray(), LINUX, Map.of()));
    }

    @Test
    void nothingIsAllowedWhenNoRuleMatches() {
        assertFalse(Rules.allows(rules("[{\"action\": \"allow\", \"os\": {\"name\": \"osx\"}}]"), WINDOWS_11, Map.of()));
    }

    @Test
    void theLastMatchingRuleWins() {
        JsonArray allExceptWindows = rules("""
                [{"action": "allow"}, {"action": "disallow", "os": {"name": "windows"}}]""");
        assertFalse(Rules.allows(allExceptWindows, WINDOWS_11, Map.of()));
        assertTrue(Rules.allows(allExceptWindows, LINUX, Map.of()));
    }

    @Test
    void archX86MeansThirtyTwoBitOnly() {
        assertFalse(Rules.allows(rules("[{\"action\": \"allow\", \"os\": {\"arch\": \"x86\"}}]"), WINDOWS_11, Map.of()));
    }

    /** Mojang picks ZGC with {min: 17134} and G1 with {max: 17134}; exactly one must apply. */
    @Test
    void versionRangeMinIsInclusiveAndMaxExclusive() {
        JsonArray min = rules("[{\"action\": \"allow\", \"os\": {\"name\": \"windows\", \"versionRange\": {\"min\": \"10.0.17134\"}}}]");
        JsonArray max = rules("[{\"action\": \"allow\", \"os\": {\"name\": \"windows\", \"versionRange\": {\"max\": \"10.0.17134\"}}}]");

        Platform atBoundary = Platform.of("windows", "x86_64", "10.0.17134");
        assertTrue(Rules.allows(min, atBoundary, Map.of()));
        assertFalse(Rules.allows(max, atBoundary, Map.of()));

        assertTrue(Rules.allows(min, WINDOWS_11, Map.of()));
        assertFalse(Rules.allows(max, WINDOWS_11, Map.of()));

        Platform older = Platform.of("windows", "x86_64", "10.0.16299");
        assertFalse(Rules.allows(min, older, Map.of()));
        assertTrue(Rules.allows(max, older, Map.of()));
    }

    @Test
    void featuresMustMatch() {
        JsonArray demo = rules("[{\"action\": \"allow\", \"features\": {\"is_demo_user\": true}}]");
        assertFalse(Rules.allows(demo, LINUX, Map.of()));
        assertTrue(Rules.allows(demo, LINUX, Map.of("is_demo_user", true)));
    }
}
