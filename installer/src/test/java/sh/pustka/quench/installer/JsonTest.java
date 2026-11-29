package sh.pustka.quench.installer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class JsonTest {
    @Test
    void writingWhatWasReadKeepsKeysOrderAndNumbersAsTheyWere() {
        String text = """
                {
                  "zeta" : 1,
                  "alpha" : {
                    "deviceId" : 9084454360494818406,
                    "ratio" : 2.50,
                    "tiny" : -1.5e-7,
                    "flags" : [true, false, null],
                    "empty" : {},
                    "none" : []
                  },
                  "name" : "Quench \\"26.3\\" \\u00e9\\n"
                }
                """;

        Object parsed = Json.parse(text);
        Object again = Json.parse(Json.write(parsed));

        assertEquals(parsed, again);
        Map<String, Object> root = Json.object(again, "root");
        assertEquals(List.of("zeta", "alpha", "name"), List.copyOf(root.keySet()));
        Map<String, Object> alpha = Json.object(root.get("alpha"), "alpha");
        assertEquals(List.of("deviceId", "ratio", "tiny", "flags", "empty", "none"), List.copyOf(alpha.keySet()));
        assertEquals("9084454360494818406", alpha.get("deviceId").toString());
        assertEquals("2.50", alpha.get("ratio").toString());
        assertEquals("-1.5e-7", alpha.get("tiny").toString());
        assertEquals("Quench \"26.3\" \u00e9\n", root.get("name"));
        assertTrue(Json.write(parsed).contains("\"deviceId\" : 9084454360494818406"));
    }

    @Test
    void writesInTheLaunchersOwnStyle() {
        Map<String, Object> value = new java.util.LinkedHashMap<>();
        value.put("a", 1);
        value.put("b", List.of());
        value.put("c", Map.of());

        assertEquals("{\n  \"a\" : 1,\n  \"b\" : [],\n  \"c\" : {}\n}\n", Json.write(value));
    }

    @Test
    void readsAByteOrderMarkAndControlCharacters() {
        assertEquals(Map.of("k", "v"), Json.parse("\uFEFF{\"k\":\"v\"}"));
        assertEquals("\"\\u0001\"\n", Json.write("\u0001"));
    }

    @Test
    void badJsonSaysWhere() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> Json.parse("{\n  \"a\" : tru\n}"));
        assertTrue(e.getMessage().contains("line 2"), e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> Json.parse("{\"a\": 1} trailing"));
        assertThrows(IllegalArgumentException.class, () -> Json.parse("[1, 2"));
        assertThrows(IllegalArgumentException.class, () -> Json.parse("{\"a\": 1.2.3}"));
    }
}
