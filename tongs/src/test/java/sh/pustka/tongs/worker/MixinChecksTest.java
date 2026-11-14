package sh.pustka.tongs.worker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MixinChecksTest {
    @TempDir
    static Path temp;
    static Path stubs;
    static Path mod;

    @BeforeAll
    static void compileMod() throws IOException {
        stubs = TestCompiler.compile(Files.createDirectory(temp.resolve("stubs")), List.of(), TestCompiler.STUBS);
        mod = TestCompiler.compile(Files.createDirectory(temp.resolve("mod")), List.of(stubs), Map.of(
                "com.example.mixin.GoodMixin", """
                        package com.example.mixin;
                        import org.spongepowered.asm.mixin.Mixin;
                        import org.spongepowered.asm.mixin.injection.Inject;
                        @Mixin(net.minecraft.client.gui.screens.TitleScreen.class)
                        public abstract class GoodMixin {
                            @Inject(method = "init") private void onInit() { }
                            @Inject(method = {"tick()V", "realmsNotificationsEnabled(I)Z", "<init>", "real*"}) private void more() { }
                            @Inject(method = "Lnet/minecraft/client/gui/screens/TitleScreen;tick()V") private void owned() { }
                            private Runnable lambda() { return () -> { }; }
                            static class Nested { }
                        }
                        """,
                "com.example.mixin.TypoMixin", """
                        package com.example.mixin;
                        import org.spongepowered.asm.mixin.Mixin;
                        import org.spongepowered.asm.mixin.injection.Inject;
                        @Mixin(targets = "net.minecraft.client.gui.screens.TitleScreen")
                        public abstract class TypoMixin {
                            @Inject(method = "initt") private void typo() { }
                            @Inject(method = "tick()I") private void wrongDescriptor() { }
                            @Inject(method = "maybe", require = 0) private void optional() { }
                        }
                        """,
                "com.example.mixin.MissingTargetMixin", """
                        package com.example.mixin;
                        @org.spongepowered.asm.mixin.Mixin(targets = "net.minecraft.client.gui.screens.Gone")
                        public abstract class MissingTargetMixin { }
                        """,
                "com.example.mixin.PseudoMixin", """
                        package com.example.mixin;
                        @org.spongepowered.asm.mixin.Pseudo
                        @org.spongepowered.asm.mixin.Mixin(targets = "some.other.mod.Gone")
                        public abstract class PseudoMixin { }
                        """,
                "com.example.mixin.NotAMixin", """
                        package com.example.mixin;
                        public class NotAMixin { }
                        """,
                "com.example.UnlistedMixin", """
                        package com.example;
                        @org.spongepowered.asm.mixin.Mixin(net.minecraft.client.gui.screens.TitleScreen.class)
                        public abstract class UnlistedMixin { }
                        """));
    }

    private static Report check(String configJson) throws IOException {
        Path resources = Files.createTempDirectory(temp, "resources");
        Files.writeString(resources.resolve("test.mixins.json"), configJson);
        Report report = new Report();
        try (ClassIndex classes = new ClassIndex(List.of(mod), List.of(stubs))) {
            MixinChecks.check(List.of("test.mixins.json"), resources, classes, report);
        }
        return report;
    }

    @Test
    void goodMixinsPass() throws IOException {
        Report report = check("""
                {"required": true, "package": "com.example.mixin", "compatibilityLevel": "JAVA_25",
                 "client": ["GoodMixin", "PseudoMixin"], "injectors": {"defaultRequire": 1}}
                """);

        // NotAMixin is in the package, which is its own error; see otherClassesInTheMixinPackageAreErrors
        assertTrue(report.errors.stream().noneMatch(e -> e.contains("GoodMixin") || e.contains("PseudoMixin")), report.errors::toString);
        assertTrue(report.warnings.stream().noneMatch(w -> w.contains("GoodMixin") || w.contains("PseudoMixin") || w.contains("unknown key")),
                report.warnings::toString);
    }

    @Test
    void injectorsMustNameAMethodOfTheTarget() throws IOException {
        Report report = check("""
                {"package": "com.example.mixin", "mixins": ["TypoMixin", "GoodMixin", "PseudoMixin", "MissingTargetMixin", "NotAMixin"]}
                """);

        assertTrue(report.errors.contains("com.example.mixin.TypoMixin.typo: @Inject's method \"initt\" isn't a method of "
                + "net.minecraft.client.gui.screens.TitleScreen; did you mean \"init\"?"), report.errors::toString);
        assertTrue(report.errors.contains("com.example.mixin.TypoMixin.wrongDescriptor: @Inject's method \"tick()I\" isn't a method of "
                + "net.minecraft.client.gui.screens.TitleScreen; did you mean \"tick\"?"), report.errors::toString);
        assertTrue(report.warnings.contains("com.example.mixin.TypoMixin.optional: @Inject's method \"maybe\" isn't a method of "
                + "net.minecraft.client.gui.screens.TitleScreen (allowed by require = 0)"), report.warnings::toString);
    }

    @Test
    void listedClassesMustBeMixinsWithTargetsThatExist() throws IOException {
        Report report = check("""
                {"package": "com.example.mixin", "mixins": ["MissingTargetMixin", "NotAMixin", "Absent", "PseudoMixin"]}
                """);

        assertTrue(report.errors.contains("com.example.mixin.MissingTargetMixin: @Mixin targets net.minecraft.client.gui.screens.Gone, "
                + "which isn't in Minecraft or on the mod's classpath"), report.errors::toString);
        assertTrue(report.errors.contains("test.mixins.json lists com.example.mixin.NotAMixin, which has no @Mixin annotation"), report.errors::toString);
        assertTrue(report.errors.contains("test.mixins.json lists Absent in \"mixins\", but com.example.mixin.Absent isn't a class in this mod"),
                report.errors::toString);
        assertTrue(report.errors.stream().noneMatch(e -> e.contains("PseudoMixin")), report.errors::toString);
    }

    @Test
    void otherClassesInTheMixinPackageAreErrors() throws IOException {
        Report report = check("""
                {"package": "com.example.mixin", "mixins": ["GoodMixin"]}
                """);

        assertTrue(report.errors.contains("com.example.mixin.NotAMixin is in the Mixin package com.example.mixin of test.mixins.json, and Mixin "
                + "won't let anything load a class there unless it's one of the config's Mixins; move it to another package"), report.errors::toString);
        // A Mixin's own nested classes and lambdas are fine
        assertTrue(report.errors.stream().noneMatch(e -> e.contains("GoodMixin$")), report.errors::toString);
    }

    @Test
    void mixinsNoConfigListsAreReported() throws IOException {
        Report report = check("""
                {"package": "com.example.mixin", "mixins": ["GoodMixin"]}
                """);

        assertTrue(report.warnings.contains("com.example.UnlistedMixin has @Mixin, but no Mixin config in quench.mod.json lists it, so it's never applied"),
                report.warnings::toString);
    }

    @Test
    void configMistakesAreReported() throws IOException {
        Report report = check("""
                {"pakage": "com.example.mixin", "compatibilityLevel": "25", "injectors": {"defaultRequired": 1}, "mixins": "GoodMixin"}
                """);

        assertTrue(report.warnings.contains("test.mixins.json: unknown key \"pakage\", which Mixin ignores"), report.warnings::toString);
        assertTrue(report.warnings.contains("test.mixins.json: unknown key \"injectors.defaultRequired\", which Mixin ignores"), report.warnings::toString);
        assertTrue(report.errors.contains("test.mixins.json: \"compatibilityLevel\" must be a Java version like \"JAVA_25\"; got \"25\""), report.errors::toString);
        assertTrue(report.errors.contains("test.mixins.json: \"package\" is missing; it names the package the config's Mixin classes are in"),
                report.errors::toString);
    }

    @Test
    void missingAndBrokenConfigsAreErrors() throws IOException {
        Path resources = Files.createTempDirectory(temp, "resources");
        Files.writeString(resources.resolve("broken.mixins.json"), "{ not json");
        Report report = new Report();
        try (ClassIndex classes = new ClassIndex(List.of(mod), List.of(stubs))) {
            MixinChecks.check(List.of("missing.mixins.json", "broken.mixins.json", "../outside.json"), resources, classes, report);
        }

        assertTrue(report.errors.contains("quench.mod.json lists the Mixin config missing.mixins.json, which isn't in the mod's resources"), report.errors::toString);
        assertTrue(report.errors.contains("quench.mod.json lists the Mixin config ../outside.json, which isn't in the mod's resources"), report.errors::toString);
        assertTrue(report.errors.stream().anyMatch(e -> e.startsWith("broken.mixins.json isn't valid JSON")), report.errors::toString);
    }

    @Test
    void selectorsAreReadInTheirPlainForms() {
        assertEquals(new MixinChecks.Selector(null, "init", null), MixinChecks.Selector.parse("init"));
        assertEquals(new MixinChecks.Selector(null, "tick", "()V"), MixinChecks.Selector.parse("tick()V"));
        assertEquals(new MixinChecks.Selector("net/minecraft/Foo", "load", "(Ljava/lang/String;)V"),
                MixinChecks.Selector.parse("Lnet/minecraft/Foo;load(Ljava/lang/String;)V"));
        assertEquals(new MixinChecks.Selector(null, "Load", "(Ljava/lang/String;)V"), MixinChecks.Selector.parse("Load(Ljava/lang/String;)V"));
        assertEquals(new MixinChecks.Selector(null, "<init>", null), MixinChecks.Selector.parse("<init>"));
        for (String unchecked : List.of("real*", "/regex/", "field:I", "name{2}", "")) {
            assertNull(MixinChecks.Selector.parse(unchecked), unchecked);
        }
    }
}
