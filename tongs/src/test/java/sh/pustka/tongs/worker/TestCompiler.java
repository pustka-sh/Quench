package sh.pustka.tongs.worker;

import static org.junit.jupiter.api.Assertions.fail;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

/** Compiles small Java sources for tests, the way a mod's build would. */
public final class TestCompiler {

    /** Stand-ins for Quench's API, Mixin's annotations and a game class, shaped like the real ones. */
    public static final Map<String, String> STUBS = Map.of(
            "sh.pustka.quench.api.ModInitializer", """
                    package sh.pustka.quench.api;
                    public interface ModInitializer { void onInitialize(); }
                    """,
            "sh.pustka.quench.api.ClientModInitializer", """
                    package sh.pustka.quench.api;
                    public interface ClientModInitializer { void onInitializeClient(); }
                    """,
            "sh.pustka.quench.api.DedicatedServerModInitializer", """
                    package sh.pustka.quench.api;
                    public interface DedicatedServerModInitializer { void onInitializeServer(); }
                    """,
            "org.spongepowered.asm.mixin.Mixin", """
                    package org.spongepowered.asm.mixin;
                    import java.lang.annotation.*;
                    @Retention(RetentionPolicy.CLASS) @Target(ElementType.TYPE)
                    public @interface Mixin { Class<?>[] value() default {}; String[] targets() default {}; }
                    """,
            "org.spongepowered.asm.mixin.Pseudo", """
                    package org.spongepowered.asm.mixin;
                    import java.lang.annotation.*;
                    @Retention(RetentionPolicy.CLASS) @Target(ElementType.TYPE)
                    public @interface Pseudo { }
                    """,
            "org.spongepowered.asm.mixin.injection.Inject", """
                    package org.spongepowered.asm.mixin.injection;
                    import java.lang.annotation.*;
                    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.METHOD)
                    public @interface Inject { String[] method() default {}; int require() default -1; }
                    """,
            "net.minecraft.client.gui.screens.TitleScreen", """
                    package net.minecraft.client.gui.screens;
                    public class TitleScreen {
                        public TitleScreen() { }
                        protected void init() { }
                        public void tick() { }
                        private boolean realmsNotificationsEnabled(int count) { return false; }
                    }
                    """);

    private TestCompiler() {
    }

    /** Compiles the sources, by class name, into {@code out}, against the classpath. */
    public static Path compile(Path out, List<Path> classpath, Map<String, String> sources) {
        try {
            Path sourceDir = Files.createTempDirectory("tongs-test-sources");
            List<String> args = new ArrayList<>(List.of("-d", out.toString(), "--release", "25", "-proc:none", "-nowarn"));
            if (!classpath.isEmpty()) {
                args.add("-cp");
                args.add(classpath.stream().map(Path::toString).collect(Collectors.joining(java.io.File.pathSeparator)));
            }
            for (Map.Entry<String, String> source : sources.entrySet()) {
                Path file = sourceDir.resolve(source.getKey().replace('.', '/') + ".java");
                Files.createDirectories(file.getParent());
                Files.writeString(file, source.getValue());
                args.add(file.toString());
            }
            JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
            ByteArrayOutputStream errors = new ByteArrayOutputStream();
            int code = javac.run(null, null, new PrintStream(errors, true, StandardCharsets.UTF_8), args.toArray(String[]::new));
            if (code != 0) {
                fail("Test sources didn't compile:\n" + errors.toString(StandardCharsets.UTF_8));
            }
            return out;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
