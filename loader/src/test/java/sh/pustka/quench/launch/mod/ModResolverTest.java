package sh.pustka.quench.launch.mod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;

class ModResolverTest {
    private static final List<ModResolver.BuiltIn> BUILT_INS = List.of(
            new ModResolver.BuiltIn("minecraft", "Minecraft", Version.parse("26.3")),
            new ModResolver.BuiltIn("quench", "Quench", Version.parse("0.1.0-SNAPSHOT")),
            new ModResolver.BuiltIn("java", "Java", Version.parse("25")));

    private static ModCandidate mod(String json) throws ModLoadingException {
        return new ModCandidate(ModMetadata.parse(json, "test"), List.of());
    }

    private static ModCandidate mod(String id, String name, String version, String extra) throws ModLoadingException {
        return mod("{\"schema\": 1, \"id\": \"" + id + "\", \"name\": \"" + name + "\", \"version\": \"" + version + "\"" + extra + "}");
    }

    @Test
    void loadsModsWhoseDependenciesAreMet() throws ModLoadingException {
        List<ModCandidate> mods = ModResolver.resolve(List.of(
                mod("api", "Some API", "2.1.0", ""),
                mod("feature", "Feature Mod", "1.0.0", ", \"depends\": {\"api\": \"2.x\", \"minecraft\": \"26.3.x\", \"quench\": \"0.1.x\"}")),
                BUILT_INS, "client");
        assertEquals(List.of("api", "feature"), mods.stream().map(m -> m.metadata().id()).toList());
    }

    @Test
    void explainsVersionMismatchesInPlainLanguage() throws ModLoadingException {
        ModLoadingException e = assertThrows(ModLoadingException.class, () -> ModResolver.resolve(List.of(
                mod("mod-a", "Mod A", "1.0.0", ", \"depends\": {\"mod-b\": \"2.x\"}"),
                mod("mod-b", "Mod B", "1.4.0", "")), BUILT_INS, "client"));
        assertEquals(List.of("Mod A needs Mod B 2.x; you have 1.4.0"), e.problems());
    }

    /** Every problem across all mods comes out of one launch. */
    @Test
    void reportsEveryConflictAtOnce() throws ModLoadingException {
        ModLoadingException e = assertThrows(ModLoadingException.class, () -> ModResolver.resolve(List.of(
                mod("mod-a", "Mod A", "1.0.0", ", \"depends\": {\"missing\": \"*\", \"minecraft\": \"26.1.x\"}"),
                mod("mod-b", "Mod B", "1.0.0", ", \"breaks\": {\"mod-a\": \"<2\"}"),
                mod("mod-b", "Mod B Copy", "1.0.0", "")), BUILT_INS, "server"));

        assertEquals(List.of(
                "Two mods have the id \"mod-b\": test and test; remove one of them",
                "Mod A needs the mod \"missing\", which isn't installed",
                "Mod A needs Minecraft 26.1.x; you have 26.3",
                "Mod B doesn't work with Mod A 1.0.0; remove one of them"), e.problems());
    }

    @Test
    void leavesOutModsForTheOtherSide() throws ModLoadingException {
        List<ModCandidate> mods = ModResolver.resolve(List.of(
                mod("hud", "HUD Mod", "1.0.0", ", \"environment\": \"client\"")), BUILT_INS, "server");
        assertEquals(List.of(), mods);
    }

    @Test
    void builtInIdsAreReserved() throws ModLoadingException {
        ModLoadingException e = assertThrows(ModLoadingException.class, () -> ModResolver.resolve(List.of(
                mod("minecraft", "Fake Minecraft", "1.0.0", "")), BUILT_INS, "client"));
        assertEquals(1, e.problems().size());
    }
}
