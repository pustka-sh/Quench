package sh.pustka.quench.launch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.net.URL;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import java.util.jar.JarFile;

import org.junit.jupiter.api.Test;

/** A broken or outdated patch must never stop a class from loading. */
class TransformerTest {
    private static final String MINECRAFT = "net.minecraft.client.Minecraft";

    private static byte[] fakeClass(String className) throws IOException {
        try (JarFile jar = new JarFile(System.getProperty("quench.test.fakeGame"));
             InputStream in = jar.getInputStream(jar.getEntry(className.replace('.', '/') + ".class"))) {
            return in.readAllBytes();
        }
    }

    private static Transformer transformer(ClassPatch patch) {
        return new Transformer(List.of(patch), TransformerTest.class.getClassLoader());
    }

    @Test
    void classesWithoutPatchesAreReturnedAsIs() throws IOException {
        byte[] original = fakeClass(MINECRAFT);
        Transformer transformer = transformer(new ClassPatch("net.minecraft.Other", "touch another class",
                applied -> ClassTransform.ACCEPT_ALL));

        assertSame(original, transformer.transform(MINECRAFT, original));
    }

    @Test
    void patchWhoseTargetIsMissingLeavesTheClassUnchanged() throws IOException {
        byte[] original = fakeClass(MINECRAFT);
        Transformer transformer = transformer(new ClassPatch(MINECRAFT, "change a method that isn't there",
                applied -> ClassTransform.transformingMethodBodies(
                        method -> method.methodName().equalsString("doesNotExist"),
                        (code, element) -> {
                            applied.run();
                            code.with(element);
                        })));

        assertSame(original, transformer.transform(MINECRAFT, original));
    }

    /** Each patch must see the previous one's output, or the second would find nothing to change. */
    @Test
    void severalPatchesOnOneClassAllApply() throws Exception {
        ClassPatch first = replaceString("net.minecraft.server.MinecraftServer", "vanilla", "quench");
        ClassPatch second = replaceString("net.minecraft.server.MinecraftServer", "quench", "quench-second");
        URL fakeGame = Path.of(System.getProperty("quench.test.fakeGame")).toUri().toURL();
        try (GameClassLoader loader = new GameClassLoader(new URL[] {fakeGame}, TransformerTest.class.getClassLoader(), List.of(first, second))) {
            Object server = loader.loadClass("net.minecraft.server.MinecraftServer").getConstructor().newInstance();
            assertEquals("quench-second", server.getClass().getMethod("getServerModName").invoke(server));
        }
    }

    @Test
    void patchesOnDifferentMethodsOfOneClassAllApply() throws Exception {
        ClassPatch upperCase = beforeReturn(MINECRAFT, "createTitle", code ->
                code.invokevirtual(ConstantDescs.CD_String, "toUpperCase", MethodTypeDesc.of(ConstantDescs.CD_String)));
        ClassPatch exclaim = beforeReturn(MINECRAFT, "title", code -> {
            code.ldc("!");
            code.invokevirtual(ConstantDescs.CD_String, "concat", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String));
        });
        URL fakeGame = Path.of(System.getProperty("quench.test.fakeGame")).toUri().toURL();
        try (GameClassLoader loader = new GameClassLoader(new URL[] {fakeGame}, TransformerTest.class.getClassLoader(), List.of(upperCase, exclaim))) {
            Object minecraft = loader.loadClass(MINECRAFT).getConstructor().newInstance();
            assertEquals("MINECRAFT 1.0-TEST!", minecraft.getClass().getMethod("title").invoke(minecraft));
        }
    }

    /** Runs the given code on the returned string just before each areturn of the method. */
    private static ClassPatch beforeReturn(String className, String method, Consumer<CodeBuilder> change) {
        return new ClassPatch(className, "change what " + method + " returns",
                applied -> ClassTransform.transformingMethodBodies(m -> m.methodName().equalsString(method), (code, element) -> {
                    if (element instanceof ReturnInstruction ret && ret.opcode() == Opcode.ARETURN) {
                        change.accept(code);
                        applied.run();
                    }
                    code.with(element);
                }));
    }

    private static ClassPatch replaceString(String className, String from, String to) {
        return new ClassPatch(className, "replace \"" + from + "\" with \"" + to + "\"",
                applied -> ClassTransform.transformingMethodBodies(method -> true, (code, element) -> {
                    if (element instanceof ConstantInstruction constant && from.equals(constant.constantValue())) {
                        code.ldc(to);
                        applied.run();
                    } else {
                        code.with(element);
                    }
                }));
    }

    @Test
    void patchThatThrowsLeavesTheClassUnchanged() throws IOException {
        byte[] original = fakeClass(MINECRAFT);
        Transformer transformer = transformer(new ClassPatch(MINECRAFT, "fail on purpose",
                applied -> ClassTransform.transformingMethodBodies(method -> true, (code, element) -> {
                    throw new IllegalStateException("broken patch");
                })));

        assertSame(original, transformer.transform(MINECRAFT, original));
    }
}
