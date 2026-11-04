package sh.pustka.quench.bench.probe;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import java.util.function.BiConsumer;

/** Adds the two {@link Probe} calls to vanilla code. Every other class passes through untouched. */
final class ProbeTransformer implements ClassFileTransformer {
    private static final ClassDesc PROBE = ClassDesc.of(Probe.class.getName());
    private static final String LOADING_OVERLAY = "net/minecraft/client/gui/screens/LoadingOverlay";
    private static final String DEDICATED_SERVER = "net/minecraft/server/dedicated/DedicatedServer";

    @Override
    public byte[] transform(ClassLoader loader, String className, Class<?> redefined, ProtectionDomain domain, byte[] bytes) {
        if (LOADING_OVERLAY.equals(className)) {
            // After gui.setOverlay(null), the overlay is gone and the title screen fully visible
            return patch(loader, bytes, "extractRenderState", "(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V", (code, element) -> {
                code.with(element);
                if (element instanceof InvokeInstruction call && call.owner().asInternalName().equals("net/minecraft/client/gui/Gui")
                        && call.name().equalsString("setOverlay")) {
                    code.aload(0);
                    code.invokestatic(PROBE, "loadingOverlayClosed", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object));
                }
            });
        }
        if (DEDICATED_SERVER.equals(className)) {
            // initServer() returns true once the server is ready, right after logging "Done"
            return patch(loader, bytes, "initServer", "()Z", (code, element) -> {
                if (element instanceof ReturnInstruction ret && ret.opcode() == Opcode.IRETURN) {
                    code.dup();
                    code.invokestatic(PROBE, "serverStarted", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_boolean));
                }
                code.with(element);
            });
        }
        return null;
    }

    private static byte[] patch(ClassLoader loader, byte[] bytes, String method, String descriptor, BiConsumer<CodeBuilder, CodeElement> code) {
        try {
            // Supertypes come from class file resources, so computing stack maps never loads a class
            ClassFile classFile = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(
                    ClassHierarchyResolver.ofResourceParsing(loader).orElse(ClassHierarchyResolver.defaultResolver())));
            CodeTransform transform = code::accept;
            return classFile.transformClass(classFile.parse(bytes), ClassTransform.transformingMethodBodies(
                    m -> m.methodName().equalsString(method) && m.methodType().equalsString(descriptor), transform));
        } catch (RuntimeException e) {
            // A failed probe must not change the game; the harness reports the missing marker
            System.err.println("[probe] couldn't instrument " + method + ": " + e);
            return null;
        }
    }
}
