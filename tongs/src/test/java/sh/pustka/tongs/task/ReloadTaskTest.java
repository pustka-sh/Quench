package sh.pustka.tongs.task;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

class ReloadTaskTest {

    private static List<ReloadTask.Line> describe(String json) {
        return ReloadTask.describe(JsonParser.parseString(json).getAsJsonObject());
    }

    @Test
    void aReloadThatChangedNothingSaysSo() {
        assertEquals(List.of(new ReloadTask.Line("Tongs: hot reload (client): nothing changed", false)), describe("""
                {"side": "client", "swapped": [], "reapplied": {}, "problems": [], "notes": [], "enhanced": true, "millis": 3}
                """));
    }

    @Test
    void swapsMixinsAndReloadsAreReported() {
        List<ReloadTask.Line> lines = describe("""
                {"side": "client", "swapped": ["net.minecraft.client.gui.screens.TitleScreen", "com.example.ExampleMod"],
                 "reapplied": {"com.example.mixin.TitleScreenMixin": ["net.minecraft.client.gui.screens.TitleScreen"], "com.example.mixin.Later": []},
                 "assets": true, "data": false, "problems": [], "notes": ["quench.mod.json changed; restart"], "enhanced": true, "millis": 195}
                """);

        assertEquals(List.of(
                new ReloadTask.Line("Tongs: hot reload (client): swapped in net.minecraft.client.gui.screens.TitleScreen, com.example.ExampleMod in 195 ms", false),
                new ReloadTask.Line("Tongs: hot reload (client): applied the Mixin com.example.mixin.TitleScreenMixin again to "
                        + "net.minecraft.client.gui.screens.TitleScreen", false),
                new ReloadTask.Line("Tongs: hot reload (client): applied the Mixin com.example.mixin.Later again; nothing it targets is loaded yet", false),
                new ReloadTask.Line("Tongs: hot reload (client): reloading assets, as F3+T does", false),
                new ReloadTask.Line("Tongs: hot reload (client): data changed, but no world is loaded to reload it into", false),
                new ReloadTask.Line("Tongs: hot reload (client): quench.mod.json changed; restart", false)), lines);
    }

    @Test
    void problemsAreWarnings() {
        List<ReloadTask.Line> lines = describe("""
                {"side": "server", "swapped": [], "reapplied": {}, "problems": ["Nothing was swapped: attempted to add a method"],
                 "notes": [], "enhanced": false, "millis": 9}
                """);

        assertEquals(List.of(new ReloadTask.Line("Tongs: hot reload (server): Nothing was swapped: attempted to add a method", true)), lines);
    }

    @Test
    void aRefusedRequestIsAWarning() {
        JsonObject report = new JsonObject();
        report.addProperty("error", "wrong token");
        assertEquals(List.of(new ReloadTask.Line("Tongs: hot reload refused the request: wrong token", true)), ReloadTask.describe(report));
    }
}
