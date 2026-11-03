package sh.pustka.tongs.minecraft;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

class LaunchArgumentsTest {
    private static final Platform WINDOWS = Platform.of("windows", "x86_64", "10.0.26200");

    private static JsonArray arguments(String json) {
        return JsonParser.parseString(json).getAsJsonArray();
    }

    @Test
    void selectKeepsPlainArgumentsAndConditionalValuesThatApply() {
        JsonArray jvm = arguments("""
                [
                  {"rules": [{"action": "allow", "os": {"name": "osx"}}], "value": ["-XstartOnFirstThread"]},
                  {"rules": [{"action": "allow", "os": {"name": "windows"}}], "value": "-XX:HeapDumpPath=x"},
                  "-cp", "${classpath}"
                ]""");

        assertEquals(List.of("-XX:HeapDumpPath=x", "-cp", "${classpath}"), LaunchArguments.select(jvm, WINDOWS, Map.of()));
    }

    @Test
    void jvmDropsTheClasspathAndArgumentsWithoutValues() {
        List<String> raw = List.of("-Djava.library.path=${natives_directory}", "-Dunknown=${nope}", "-cp", "${classpath}", "-Xss1M");

        assertEquals(List.of("-Djava.library.path=C:/natives", "-Xss1M"),
                LaunchArguments.jvm(raw, Map.of("natives_directory", "C:/natives")));
    }

    @Test
    void gameDropsAFlagTogetherWithItsMissingValue() {
        List<String> raw = List.of("--username", "${auth_player_name}", "--xuid", "${auth_xuid}", "--versionType", "${version_type}");

        assertEquals(List.of("--username", "Dev", "--versionType", "release"),
                LaunchArguments.game(raw, Map.of("auth_player_name", "Dev", "version_type", "release")));
    }

    @Test
    void valuesAreInsertedLiterally() {
        // A path with "$" must not be read as a regex group reference
        assertEquals(List.of("--gameDir", "C:/run/$weird"),
                LaunchArguments.game(List.of("--gameDir", "${game_directory}"), Map.of("game_directory", "C:/run/$weird")));
    }
}
