package sh.pustka.quench.impl.crash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import sh.pustka.quench.impl.Mods;

class CrashBlameTest {
    /** Example Mod's classes are under com.example, Other Mod's under org.other, and Example Mod has a Mixin on the title screen. */
    private static final CrashBlame.Sources SOURCES = new CrashBlame.Sources() {
        @Override
        public String ownerOf(String className) {
            if (className.startsWith("com.example.")) {
                return "examplemod";
            }
            if (className.startsWith("org.other.")) {
                return "othermod";
            }
            return className.startsWith("sh.pustka.quench.impl.") ? CrashBlame.QUENCH : null;
        }

        @Override
        public Map<String, List<String>> mixinsOn(String className) {
            return className.equals("net.minecraft.client.gui.screens.TitleScreen")
                    ? Map.of("examplemod", List.of("examplemod.mixins.json:TitleScreenMixin"))
                    : Map.of();
        }

        @Override
        public boolean isMod(String id) {
            return id.equals("examplemod") || id.equals("othermod");
        }
    };

    @Test
    void aModsOwnCodeIsTheCulprit() {
        CrashBlame.Verdict verdict = CrashBlame.blame(thrown("com.example.RubyMarker#tick", "net.minecraft.world.entity.Entity#tick",
                "net.minecraft.server.level.ServerLevel#tickNonPassenger"), SOURCES);

        assertTrue(verdict.certain());
        assertEquals(List.of("examplemod"), verdict.culprits());
        assertEquals("Example Mod (examplemod) crashed while ticking entity. Update it or remove it.", headline(verdict, "Ticking entity"));
    }

    @Test
    void aMixinHandlerSaysWhoseItIs() {
        CrashBlame.Verdict verdict = CrashBlame.blame(thrown("net.minecraft.client.gui.screens.TitleScreen#handler$zza000$examplemod$onInit",
                "net.minecraft.client.gui.screens.TitleScreen#init", "net.minecraft.client.Minecraft#setScreen"), SOURCES);

        assertTrue(verdict.certain());
        assertEquals(List.of("examplemod"), verdict.culprits());
        assertEquals(CrashBlame.Kind.MIXIN_HANDLER, verdict.evidence().getFirst().kind());
    }

    @Test
    void aClassAModChangedIsOnlyACandidate() {
        CrashBlame.Verdict verdict = CrashBlame.blame(thrown("net.minecraft.client.gui.screens.TitleScreen#extractRenderState",
                "net.minecraft.client.Minecraft#run"), SOURCES);

        assertFalse(verdict.certain());
        assertEquals(List.of("examplemod"), verdict.culprits());
        assertEquals("No mod's own code is in this crash while rendering screen, but Example Mod (examplemod) changed classes in it "
                + "with Mixins, so it may be the cause.", headline(verdict, "Rendering screen"));
    }

    @Test
    void twoModsMakeItUnclearNearestFirst() {
        CrashBlame.Verdict verdict = CrashBlame.blame(thrown("org.other.Api#call", "com.example.ExampleMod#onTick",
                "net.minecraft.server.MinecraftServer#tickServer"), SOURCES);

        assertFalse(verdict.certain());
        assertEquals(List.of("othermod", "examplemod"), verdict.culprits());
        assertEquals("Quench can't tell which mod caused this crash. Most likely Other Mod (othermod) or Example Mod (examplemod).",
                headline(verdict, "Unexpected error"));
    }

    @Test
    void causesAndSuppressedExceptionsCount() {
        RuntimeException cause = thrown("com.example.RubyMarker#tick");
        RuntimeException wrapper = new RuntimeException("Ticking entity", cause);
        wrapper.setStackTrace(frames("net.minecraft.server.level.ServerLevel#tick"));
        RuntimeException closing = thrown("net.minecraft.server.MinecraftServer#stopServer");
        closing.addSuppressed(thrown("org.other.Saver#save"));

        assertEquals(List.of("examplemod"), CrashBlame.blame(wrapper, SOURCES).culprits());
        assertEquals(List.of("othermod"), CrashBlame.blame(closing, SOURCES).culprits());
    }

    @Test
    void anEntrypointThatFailedIsTheCulpritThoughQuenchRanIt() {
        // Quench's own code runs the entrypoint, so it's in the stack beneath the mod's
        RuntimeException failed = new Mods.ModEntrypointException("examplemod", "Example Mod (examplemod) crashed in its main entrypoint",
                thrown("com.example.ExampleMod#onInitialize", "sh.pustka.quench.impl.Mods#run", "net.minecraft.server.Bootstrap#bootStrap"));
        failed.setStackTrace(frames("sh.pustka.quench.impl.Mods#run", "net.minecraft.server.Bootstrap#bootStrap"));

        CrashBlame.Verdict verdict = CrashBlame.blame(failed, SOURCES);

        assertTrue(verdict.certain());
        assertEquals(List.of("examplemod"), verdict.culprits());
        assertEquals(CrashBlame.Kind.ENTRYPOINT, verdict.evidence().getFirst().kind());
    }

    @Test
    void anEntrypointThatCouldntLoadIsTheCulpritToo() {
        // Loading a missing class fails in Quench's code, with nothing of the mod's in the stack
        RuntimeException failed = new Mods.ModEntrypointException("examplemod", "Example Mod (examplemod) failed to load its main entrypoint",
                thrown("sh.pustka.quench.impl.Mods#run"));

        assertEquals(List.of("examplemod"), CrashBlame.blame(failed, SOURCES).culprits());
    }

    @Test
    void quenchCountsWhenItsCodeIsNearerTheErrorThanAMods() {
        CrashBlame.Verdict verdict = CrashBlame.blame(thrown("sh.pustka.quench.impl.anneal.ChunkPlaceholders#convert",
                "net.minecraft.server.level.ServerChunkCache#getChunk", "com.example.ChunkLoader#tick"), SOURCES);

        assertFalse(verdict.certain());
        assertEquals(List.of(CrashBlame.QUENCH, "examplemod"), verdict.culprits());
    }

    @Test
    void lambdasAndHiddenClassesBelongToTheirClass() {
        assertEquals(List.of("examplemod"), CrashBlame.blame(thrown("com.example.ExampleMod$$Lambda/0x000001f00123#run"), SOURCES).culprits());
        assertEquals("com.example.Thing", CrashBlame.outerName("com.example.Thing/0x0000abcd"));
    }

    @Test
    void quenchsOwnCodeNamesQuench() {
        CrashBlame.Verdict verdict = CrashBlame.blame(thrown("sh.pustka.quench.impl.anneal.Anneal#onChunkLoad",
                "net.minecraft.world.level.chunk.storage.SerializableChunkData#parse"), SOURCES);

        assertEquals("Quench itself crashed while loading chunk. That's a bug in Quench; please report it.", headline(verdict, "Loading chunk"));
    }

    @Test
    void vanillaAloneNamesNoMod() {
        CrashBlame.Verdict verdict = CrashBlame.blame(thrown("net.minecraft.client.Minecraft#runTick", "net.minecraft.client.main.Main#main",
                "sh.pustka.quench.launch.Launch#run"), SOURCES);

        assertTrue(verdict.nothingFound());
        assertEquals("No mod's code was involved, so this crash while initializing game looks like a problem in Minecraft itself or in Quench.",
                headline(verdict, "Initializing game"));
    }

    @Test
    void onlyAnInjectorsNameCountsAsAMixinHandler() {
        assertEquals("examplemod", CrashBlame.injectedBy("redirect$zzb001$examplemod$getHeight", SOURCES));
        // A lambda's name has dollar signs too, but isn't something a mod injected
        assertEquals(null, CrashBlame.injectedBy("lambda$examplemod$0", SOURCES));
        assertEquals(null, CrashBlame.injectedBy("handler$zza000$onInit", SOURCES));
        assertEquals("", CrashBlame.during("Unexpected error"));
        assertEquals(" while running the server", CrashBlame.during("Exception in server tick loop"));
    }

    private static String headline(CrashBlame.Verdict verdict, String activity) {
        return CrashBlame.headline(verdict, activity, id -> switch (id) {
            case "examplemod" -> "Example Mod (examplemod)";
            case "othermod" -> "Other Mod (othermod)";
            default -> id;
        });
    }

    /** A throwable thrown from the first frame, called from the ones after it, each "class#method". */
    private static RuntimeException thrown(String... frames) {
        RuntimeException thrown = new RuntimeException("boom");
        thrown.setStackTrace(frames(frames));
        return thrown;
    }

    private static StackTraceElement[] frames(String... frames) {
        StackTraceElement[] elements = new StackTraceElement[frames.length];
        for (int i = 0; i < frames.length; i++) {
            String[] parts = frames[i].split("#");
            elements[i] = new StackTraceElement(parts[0], parts[1], null, -1);
        }
        return elements;
    }
}
