package sh.pustka.quench.launch;

import static java.lang.constant.ConstantDescs.CD_String;

import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.List;

/** The vanilla changes Quench makes on its own, before any mod loads. */
final class GamePatches {
    private static final ClassDesc BRANDING = ClassDesc.of("sh.pustka.quench.impl.client.Branding");
    private static final ClassDesc MODS = ClassDesc.of("sh.pustka.quench.impl.Mods");
    private static final String GUI = "net/minecraft/client/gui/GuiGraphicsExtractor";
    private static final String TEXT = "(Lnet/minecraft/client/gui/Font;Ljava/lang/String;III)V";

    private GamePatches() {
    }

    /** The client also runs an integrated server for singleplayer, so it gets the server's patches too. */
    static List<ClassPatch> client() {
        return List.of(modEntrypoints(), clientBrand(), serverBrand(), windowTitle(), titleScreen());
    }

    static List<ClassPatch> server() {
        return List.of(modEntrypoints(), serverBrand());
    }

    /**
     * Runs mod entrypoints when {@code Bootstrap.bootStrap()} returns. Both mains call it early,
     * before the window opens or the server starts, and Minecraft's built-in registries exist once
     * it has run.
     */
    private static ClassPatch modEntrypoints() {
        return new ClassPatch("net.minecraft.server.Bootstrap", "run mod entrypoints after Minecraft's bootstrap",
                applied -> inMethod("bootStrap", "()V", (code, element) -> {
                    if (element instanceof ReturnInstruction ret && ret.opcode() == Opcode.RETURN) {
                        code.invokestatic(MODS, "onBootstrap", MethodTypeDesc.of(ConstantDescs.CD_void));
                        applied.run();
                    }
                    code.with(element);
                }));
    }

    /**
     * Reports the client brand as "quench", the way every loader identifies itself. Servers,
     * the F3 screen and crash reports read it, and vanilla's modded check marks the game as
     * modded (the "*" in the window title, "(Modded)" on the title screen).
     */
    private static ClassPatch clientBrand() {
        return brand("net.minecraft.client.ClientBrandRetriever", "getClientModName", "client");
    }

    /** Reports the server brand as "quench", which clients see in F3 and crash reports name. */
    private static ClassPatch serverBrand() {
        return brand("net.minecraft.server.MinecraftServer", "getServerModName", "server");
    }

    private static ClassPatch brand(String className, String method, String side) {
        return new ClassPatch(className, "report the " + side + " brand as quench",
                applied -> inMethod(method, "()Ljava/lang/String;", (code, element) -> {
                    if (element instanceof ConstantInstruction constant && "vanilla".equals(constant.constantValue())) {
                        code.ldc("quench");
                        applied.run();
                    } else {
                        code.with(element);
                    }
                }));
    }

    /** "Minecraft* 26.3" becomes "Minecraft* 26.3 (Quench 0.1.0)" by wrapping the version name. */
    private static ClassPatch windowTitle() {
        return new ClassPatch("net.minecraft.client.Minecraft", "show Quench in the window title",
                applied -> inMethod("createTitle", "()Ljava/lang/String;", (code, element) -> {
                    code.with(element);
                    if (isCall(element, "net/minecraft/WorldVersion", "name", "()Ljava/lang/String;")) {
                        code.invokestatic(BRANDING, "windowTitleVersion", MethodTypeDesc.of(CD_String, CD_String));
                        applied.run();
                    }
                }));
    }

    /**
     * Redirects the call that draws "Minecraft 26.3" in the bottom-left corner to a hook
     * that draws it plus a Quench line above, in the same fading color.
     */
    private static ClassPatch titleScreen() {
        return new ClassPatch("net.minecraft.client.gui.screens.TitleScreen", "show Quench on the title screen", applied -> {
            boolean[] redirected = {false};
            return inMethod("extractRenderState", "(L" + GUI + ";IIF)V", (code, element) -> {
                if (!redirected[0] && isCall(element, GUI, "text", TEXT)) {
                    // The receiver becomes the first argument, so the operand stack is unchanged
                    code.invokestatic(BRANDING, "titleScreenVersion", MethodTypeDesc.ofDescriptor("(L" + GUI + ";" + TEXT.substring(1)));
                    redirected[0] = true;
                    applied.run();
                } else {
                    code.with(element);
                }
            });
        });
    }

    private static ClassTransform inMethod(String name, String descriptor, CodeTransform code) {
        return ClassTransform.transformingMethodBodies(
                method -> method.methodName().equalsString(name) && method.methodType().equalsString(descriptor), code);
    }

    private static boolean isCall(CodeElement element, String owner, String name, String descriptor) {
        return element instanceof InvokeInstruction call
                && call.owner().asInternalName().equals(owner)
                && call.name().equalsString(name)
                && call.type().equalsString(descriptor);
    }
}
