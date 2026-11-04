package sh.pustka.quench.bench.probe;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.TypeKind;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Adds the two {@link Probe} calls to vanilla code. Every other class passes through untouched.
 *
 * <p>The calls go through the system class loader by reflection instead of naming
 * {@code Probe} directly. Fabric's class loader refuses classes it hasn't exposed to the game,
 * and the probe jar is one of them; reflection needs nothing but JDK classes, which every
 * loader allows, so all profiles run the same injected code.
 */
final class ProbeTransformer implements ClassFileTransformer {
    private static final String LOADING_OVERLAY = "net/minecraft/client/gui/screens/LoadingOverlay";
    private static final String DEDICATED_SERVER = "net/minecraft/server/dedicated/DedicatedServer";

    private static final ClassDesc CD_METHOD = ClassDesc.of("java.lang.reflect.Method");
    private static final ClassDesc CD_CLASS_LOADER = ClassDesc.of("java.lang.ClassLoader");

    @Override
    public byte[] transform(ClassLoader loader, String className, Class<?> redefined, ProtectionDomain domain, byte[] bytes) {
        if (LOADING_OVERLAY.equals(className)) {
            // After gui.setOverlay(null), the overlay is gone and the title screen fully visible
            return patch(loader, bytes, "extractRenderState", "(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V", (code, element) -> {
                code.with(element);
                if (element instanceof InvokeInstruction call && call.owner().asInternalName().equals("net/minecraft/client/gui/Gui")
                        && call.name().equalsString("setOverlay")) {
                    callProbe(code, "loadingOverlayClosed", argument -> argument.aload(0));
                }
            });
        }
        if (DEDICATED_SERVER.equals(className)) {
            // initServer() returns true once the server is ready, right after logging "Done"
            return patch(loader, bytes, "initServer", "()Z", (code, element) -> {
                if (element instanceof ReturnInstruction ret && ret.opcode() == Opcode.IRETURN) {
                    int started = code.allocateLocal(TypeKind.REFERENCE);
                    code.dup();
                    code.invokestatic(ConstantDescs.CD_Boolean, "valueOf", MethodTypeDesc.of(ConstantDescs.CD_Boolean, ConstantDescs.CD_boolean));
                    code.astore(started);
                    callProbe(code, "serverStarted", argument -> argument.aload(started));
                }
                code.with(element);
            });
        }
        return null;
    }

    /**
     * Emits {@code ClassLoader.getSystemClassLoader().loadClass(Probe).getMethod(name, Object.class)
     * .invoke(null, argument)}, leaving the operand stack as it found it.
     */
    private static void callProbe(CodeBuilder code, String method, Consumer<CodeBuilder> pushArgument) {
        code.invokestatic(CD_CLASS_LOADER, "getSystemClassLoader", MethodTypeDesc.of(CD_CLASS_LOADER));
        code.ldc(Probe.class.getName());
        code.invokevirtual(CD_CLASS_LOADER, "loadClass", MethodTypeDesc.of(ConstantDescs.CD_Class, ConstantDescs.CD_String));
        code.ldc(method);
        code.iconst_1();
        code.anewarray(ConstantDescs.CD_Class);
        code.dup();
        code.iconst_0();
        code.ldc(ConstantDescs.CD_Object);
        code.aastore();
        code.invokevirtual(ConstantDescs.CD_Class, "getMethod", MethodTypeDesc.of(CD_METHOD, ConstantDescs.CD_String, ConstantDescs.CD_Class.arrayType()));
        code.aconst_null();
        code.iconst_1();
        code.anewarray(ConstantDescs.CD_Object);
        code.dup();
        code.iconst_0();
        pushArgument.accept(code);
        code.aastore();
        code.invokevirtual(CD_METHOD, "invoke", MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_Object, ConstantDescs.CD_Object.arrayType()));
        code.pop();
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
