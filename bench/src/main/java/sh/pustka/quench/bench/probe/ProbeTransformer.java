package sh.pustka.quench.bench.probe;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.MethodModel;
import java.lang.classfile.MethodTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.TypeKind;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Adds the {@link Probe} calls to vanilla code: phase timestamps along startup, and the final
 * marker. Every other class passes through untouched.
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

    /** One method to change and how. */
    private record MethodPatch(String name, String descriptor, CodeTransform code) {
    }

    private static final Map<String, List<MethodPatch>> PATCHES = Map.of(
            "net/minecraft/client/main/Main", List.of(
                    new MethodPatch("main", "([Ljava/lang/String;)V", atEntry("main"))),
            LOADING_OVERLAY, List.of(
                    // Minecraft creates the overlay when it starts loading resources
                    new MethodPatch("<init>", "(Lnet/minecraft/client/Minecraft;Lnet/minecraft/server/packs/resources/ReloadInstance;Ljava/util/function/Consumer;Z)V",
                            atEntry("reloadStart")),
                    // tick() sets fadeOutStart once the reload is done and the overlay may fade out
                    new MethodPatch("tick", "()V", (code, element) -> {
                        code.with(element);
                        if (element instanceof FieldInstruction field && field.opcode() == Opcode.PUTFIELD
                                && field.name().equalsString("fadeOutStart")) {
                            callProbe(code, "phase", argument -> argument.ldc("reloadDone"));
                        }
                    }),
                    // After gui.setOverlay(null), the overlay is gone and the title screen fully visible
                    new MethodPatch("extractRenderState", "(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V", (code, element) -> {
                        code.with(element);
                        if (element instanceof InvokeInstruction call && call.owner().asInternalName().equals("net/minecraft/client/gui/Gui")
                                && call.name().equalsString("setOverlay")) {
                            callProbe(code, "loadingOverlayClosed", argument -> argument.aload(0));
                        }
                    })),
            // Opening the OpenAL device happens during the resource reload
            "net/minecraft/client/sounds/SoundEngine", List.of(
                    new MethodPatch("loadLibrary", "()V", around("soundStart", "soundDone"))),
            "net/minecraft/server/Main", List.of(
                    new MethodPatch("main", "([Ljava/lang/String;)V", atEntry("main"))),
            DEDICATED_SERVER, List.of(
                    new MethodPatch("initServer", "()Z", new CodeTransform() {
                        @Override
                        public void atStart(CodeBuilder code) {
                            callProbe(code, "phase", argument -> argument.ldc("initServer"));
                        }

                        // initServer() returns true once the server is ready, right after logging "Done"
                        @Override
                        public void accept(CodeBuilder code, CodeElement element) {
                            if (element instanceof ReturnInstruction ret && ret.opcode() == Opcode.IRETURN) {
                                int started = code.allocateLocal(TypeKind.REFERENCE);
                                code.dup();
                                code.invokestatic(ConstantDescs.CD_Boolean, "valueOf", MethodTypeDesc.of(ConstantDescs.CD_Boolean, ConstantDescs.CD_boolean));
                                code.astore(started);
                                callProbe(code, "serverStarted", argument -> argument.aload(started));
                            }
                            code.with(element);
                        }
                    })));

    @Override
    public byte[] transform(ClassLoader loader, String className, Class<?> redefined, ProtectionDomain domain, byte[] bytes) {
        List<MethodPatch> patches = className == null ? null : PATCHES.get(className);
        if (patches == null) {
            return null;
        }
        try {
            // Supertypes come from class file resources, so computing stack maps never loads a class
            ClassFile classFile = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(
                    ClassHierarchyResolver.ofResourceParsing(loader).orElse(ClassHierarchyResolver.defaultResolver())));
            // One transform that hands each method to its patch. Chaining one transformingMethodBodies
            // per patch with andThen applied none of them when a class had several.
            ClassTransform transform = (builder, element) -> {
                if (element instanceof MethodModel method) {
                    for (MethodPatch patch : patches) {
                        if (method.methodName().equalsString(patch.name()) && method.methodType().equalsString(patch.descriptor())) {
                            builder.transformMethod(method, MethodTransform.transformingCode(patch.code()));
                            return;
                        }
                    }
                }
                builder.with(element);
            };
            return classFile.transformClass(classFile.parse(bytes), transform);
        } catch (RuntimeException e) {
            // A failed probe must not change the game; the harness reports the missing marker
            System.err.println("[probe] couldn't instrument " + className + ": " + e);
            return null;
        }
    }

    /** Records a phase the moment the method starts. Safe in constructors: it doesn't touch {@code this}. */
    private static CodeTransform atEntry(String phase) {
        return new CodeTransform() {
            @Override
            public void atStart(CodeBuilder code) {
                callProbe(code, "phase", argument -> argument.ldc(phase));
            }

            @Override
            public void accept(CodeBuilder code, CodeElement element) {
                code.with(element);
            }
        };
    }

    /** Records one phase when a void method starts and another when it returns. */
    private static CodeTransform around(String startPhase, String endPhase) {
        return new CodeTransform() {
            @Override
            public void atStart(CodeBuilder code) {
                callProbe(code, "phase", argument -> argument.ldc(startPhase));
            }

            @Override
            public void accept(CodeBuilder code, CodeElement element) {
                if (element instanceof ReturnInstruction ret && ret.opcode() == Opcode.RETURN) {
                    callProbe(code, "phase", argument -> argument.ldc(endPhase));
                }
                code.with(element);
            }
        };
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
}
