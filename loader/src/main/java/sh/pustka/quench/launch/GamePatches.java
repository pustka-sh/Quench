package sh.pustka.quench.launch;

import static java.lang.constant.ConstantDescs.CD_String;

import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Label;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** The vanilla changes Quench makes on its own, before any mod loads. */
final class GamePatches {
    private static final ClassDesc BRANDING = ClassDesc.of("sh.pustka.quench.impl.client.Branding");
    private static final ClassDesc MODS = ClassDesc.of("sh.pustka.quench.impl.Mods");
    private static final ClassDesc DATA_FIXER_CHECKS = ClassDesc.of("sh.pustka.quench.impl.DataFixerChecks");
    private static final ClassDesc QUENCH_COMMANDS = ClassDesc.of("sh.pustka.quench.impl.QuenchCommands");
    private static final ClassDesc MOD_PACKS = ClassDesc.of("sh.pustka.quench.impl.packs.ModPacks");
    private static final ClassDesc ATLAS_CACHE = ClassDesc.of("sh.pustka.quench.impl.client.AtlasCache");
    private static final ClassDesc MODEL_CACHE = ClassDesc.of("sh.pustka.quench.impl.client.ModelCache");
    private static final ClassDesc SHADER_CACHE = ClassDesc.of("sh.pustka.quench.impl.client.ShaderCache");
    private static final ClassDesc QUENCH_CRASHES = ClassDesc.of("sh.pustka.quench.impl.crash.QuenchCrashes");
    private static final ClassDesc ANNEAL = ClassDesc.of("sh.pustka.quench.impl.anneal.Anneal");
    private static final ClassDesc ITEM_PLACEHOLDERS = ClassDesc.of("sh.pustka.quench.impl.anneal.ItemPlaceholders");
    private static final ClassDesc ENTITY_PLACEHOLDERS = ClassDesc.of("sh.pustka.quench.impl.anneal.EntityPlaceholders");
    private static final ClassDesc FAST_STARTUP = ClassDesc.of("sh.pustka.quench.impl.FastStartup");
    private static final ClassDesc CLIENT_STARTUP = ClassDesc.of("sh.pustka.quench.impl.client.ClientStartup");
    private static final MethodTypeDesc NO_ARGS = MethodTypeDesc.of(ConstantDescs.CD_void);
    private static final String GUI = "net/minecraft/client/gui/GuiGraphicsExtractor";
    private static final String TEXT = "(Lnet/minecraft/client/gui/Font;Ljava/lang/String;III)V";

    private GamePatches() {
    }

    /** The client also runs an integrated server for singleplayer, so it gets the server's patches too. */
    static List<ClassPatch> client() {
        List<ClassPatch> patches = new ArrayList<>(List.of(modRegistration(), modEntrypoints(), modEntityTypes(), modPacks(), quenchCommands()));
        patches.addAll(crashReports());
        patches.add(crashWindow());
        patches.addAll(anneal());
        patches.addAll(atlasCache());
        patches.addAll(modelCache());
        patches.addAll(shaderCache());
        patches.addAll(fastStartup(true));
        patches.addAll(List.of(clientBrand(), serverBrand(), windowTitle(), titleScreen()));
        return List.copyOf(patches);
    }

    /**
     * Vanilla's startup work moved off the main thread, or done once instead of thousands of
     * times, unless {@code -Dquench.fastStartup=false}; see {@code FastStartup}. The client's
     * loading screen also fades out sooner, unless {@code -Dquench.loadingScreen=vanilla}.
     */
    private static List<ClassPatch> fastStartup(boolean client) {
        List<ClassPatch> patches = new ArrayList<>();
        if (!"false".equalsIgnoreCase(System.getProperty("quench.fastStartup"))) {
            patches.add(client ? clientLibraries() : serverCrashPreload());
            patches.add(blockCaches());
            // The center and rigid support types; enum constants with bodies are numbered in order
            patches.add(supportCheck("net.minecraft.world.level.block.SupportType$2"));
            patches.add(supportCheck("net.minecraft.world.level.block.SupportType$3"));
        }
        if (client && !"vanilla".equalsIgnoreCase(System.getProperty("quench.loadingScreen", "short"))) {
            patches.add(loadingScreen());
        }
        return patches;
    }

    /**
     * In the client's main: the native libraries load on a thread of their own while the main
     * thread bootstraps, the crash report warm-up runs after them on another, and the main thread
     * waits for the libraries just before {@code ClientBootstrap}, the first code that needs them.
     * The three changes are made together or not at all.
     */
    private static ClassPatch clientLibraries() {
        return new ClassPatch("net.minecraft.client.main.Main", "load native libraries and preload crash reports off the main thread",
                applied -> inMethod("main", "([Ljava/lang/String;)V", new CodeTransform() {
                    private boolean loads;
                    private boolean preloads;
                    private boolean waits;

                    @Override
                    public void accept(CodeBuilder code, CodeElement element) {
                        if (isCall(element, "com/mojang/blaze3d/platform/NativeLibrariesBootstrap", "loadLibraries", "()V")) {
                            code.invokestatic(CLIENT_STARTUP, "loadLibrariesInBackground", NO_ARGS);
                            loads = true;
                        } else if (isCall(element, "net/minecraft/CrashReport", "preload", "()V")) {
                            code.invokestatic(FAST_STARTUP, "preloadCrashReport", NO_ARGS);
                            preloads = true;
                        } else if (loads && !waits && isCall(element, "net/minecraft/client/ClientBootstrap", "bootstrap", "()V")) {
                            code.invokestatic(CLIENT_STARTUP, "awaitLibraries", NO_ARGS);
                            code.with(element);
                            waits = true;
                        } else {
                            code.with(element);
                        }
                    }

                    @Override
                    public void atEnd(CodeBuilder code) {
                        if (loads && preloads && waits) {
                            applied.run();
                        }
                    }
                }));
    }

    /** In the dedicated server's main, the crash report warm-up runs on a thread of its own. */
    private static ClassPatch serverCrashPreload() {
        return new ClassPatch("net.minecraft.server.Main", "preload crash reports off the main thread",
                applied -> inMethod("main", "([Ljava/lang/String;)V", (code, element) -> {
                    if (isCall(element, "net/minecraft/CrashReport", "preload", "()V")) {
                        code.invokestatic(FAST_STARTUP, "preloadCrashReport", NO_ARGS);
                        applied.run();
                    } else {
                        code.with(element);
                    }
                }));
    }

    /**
     * Brackets the loop in {@code Blocks} that builds every block state's cache, its only use of
     * {@code SolidDebugger.runAndDump}, so the support checks made in it are remembered.
     */
    private static ClassPatch blockCaches() {
        return new ClassPatch("net.minecraft.world.level.block.state.SolidDebugger", "remember support checks while block state caches are built",
                applied -> inMethod("runAndDump", "(Ljava/lang/Runnable;)V", new CodeTransform() {
                    @Override
                    public void atStart(CodeBuilder code) {
                        code.invokestatic(FAST_STARTUP, "beginBlockCaches", NO_ARGS);
                    }

                    @Override
                    public void accept(CodeBuilder code, CodeElement element) {
                        if (element instanceof ReturnInstruction) {
                            code.invokestatic(FAST_STARTUP, "endBlockCaches", NO_ARGS);
                            applied.run();
                        }
                        code.with(element);
                    }
                }));
    }

    /** Sends one of vanilla's support checks through {@code FastStartup}, which reuses checks of the same shapes. */
    private static ClassPatch supportCheck(String className) {
        MethodTypeDesc join = MethodTypeDesc.ofDescriptor(
                "(Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/BooleanOp;)Z");
        return new ClassPatch(className, "reuse support checks of shapes already checked",
                applied -> inMethod("isSupporting",
                        "(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Direction;)Z",
                        (code, element) -> {
                            if (isCall(element, "net/minecraft/world/phys/shapes/Shapes", "joinIsNotEmpty", join.descriptorString())) {
                                code.invokestatic(FAST_STARTUP, "joinIsNotEmpty", join);
                                applied.run();
                            } else {
                                code.with(element);
                            }
                        }));
    }

    /** Has the loading screen's fade-out start from a time {@code ClientStartup} moves back, so the logo leaves sooner. */
    private static ClassPatch loadingScreen() {
        return new ClassPatch("net.minecraft.client.gui.screens.LoadingOverlay", "fade the loading screen out sooner",
                applied -> inMethod("tick", "()V", (code, element) -> {
                    if (element instanceof FieldInstruction field && field.opcode() == Opcode.PUTFIELD
                            && field.owner().asInternalName().equals("net/minecraft/client/gui/screens/LoadingOverlay")
                            && field.name().equalsString("fadeOutStart")) {
                        code.invokestatic(CLIENT_STARTUP, "fadeOutStart", MethodTypeDesc.of(ConstantDescs.CD_long, ConstantDescs.CD_long));
                        applied.run();
                    }
                    code.with(element);
                }));
    }

    /** The shader cache's hooks, unless {@code -Dquench.shaderCache=false} turns it off; see {@code ShaderCache}. */
    private static List<ClassPatch> shaderCache() {
        if ("false".equalsIgnoreCase(System.getProperty("quench.shaderCache"))) {
            return List.of();
        }
        return List.of(shaderCacheSources(), shaderCachePipelines(), shaderCacheGlsl(), shaderCacheSaving());
    }

    /**
     * Starts the shader cache on a reload's shaders as {@code ShaderManager.loadConfigs} starts,
     * and tells it which sources the reload compiles from as it returns.
     */
    private static ClassPatch shaderCacheSources() {
        ClassDesc resources = ClassDesc.of("net.minecraft.server.packs.resources.ResourceManager");
        ClassDesc source = ClassDesc.of("com.mojang.renderpearl.api.pipeline.ShaderSource");
        return new ClassPatch("net.minecraft.client.renderer.ShaderManager", "load shaders from the shader cache",
                applied -> inMethod("loadConfigs", "(Lnet/minecraft/server/packs/resources/ResourceManager;)Lnet/minecraft/client/renderer/ShaderManager$Configs;",
                        new CodeTransform() {
                            @Override
                            public void atStart(CodeBuilder code) {
                                code.aload(0);
                                code.invokestatic(SHADER_CACHE, "loadingConfigs", MethodTypeDesc.of(ConstantDescs.CD_void, resources));
                                applied.run();
                            }

                            @Override
                            public void accept(CodeBuilder code, CodeElement element) {
                                if (element instanceof ReturnInstruction ret && ret.opcode() == Opcode.ARETURN) {
                                    code.dup();
                                    code.invokestatic(SHADER_CACHE, "loadedConfigs", MethodTypeDesc.of(ConstantDescs.CD_void, source));
                                    applied.run();
                                }
                                code.with(element);
                            }
                        }));
    }

    /**
     * Lets the shader cache answer {@code PipelineBuilder.generateBackendCreateInfo}, which compiles
     * a pipeline's shaders to SPIR-V and works out its bindings, and see what vanilla compiles when
     * it doesn't.
     */
    private static ClassPatch shaderCachePipelines() {
        ClassDesc createInfo = ClassDesc.of("com.mojang.renderpearl.backend.api.BackendRenderPipeline$CreateInfo");
        ClassDesc pipeline = ClassDesc.of("com.mojang.renderpearl.api.pipeline.RenderPipeline");
        ClassDesc source = ClassDesc.of("com.mojang.renderpearl.api.pipeline.ShaderSource");
        ClassDesc shaders = ClassDesc.of("it.unimi.dsi.fastutil.objects.ReferenceArrayList");
        ClassDesc bindings = ClassDesc.of("it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap");
        MethodTypeDesc method = MethodTypeDesc.of(createInfo, pipeline, source, shaders, bindings);
        return new ClassPatch("com.mojang.renderpearl.frontend.shaders.PipelineBuilder", "compile pipelines from the shader cache",
                applied -> inMethod("generateBackendCreateInfo", method.descriptorString(), new CodeTransform() {
                    @Override
                    public void atStart(CodeBuilder code) {
                        Label vanilla = code.newLabel();
                        code.aload(1);
                        code.aload(2);
                        code.aload(3);
                        code.aload(4);
                        code.invokestatic(SHADER_CACHE, "createInfo", method);
                        code.dup();
                        code.ifnull(vanilla);
                        code.areturn();
                        code.labelBinding(vanilla);
                        code.pop();
                        applied.run();
                    }

                    @Override
                    public void accept(CodeBuilder code, CodeElement element) {
                        if (element instanceof ReturnInstruction ret && ret.opcode() == Opcode.ARETURN) {
                            code.aload(1);
                            code.aload(2);
                            code.aload(4);
                            code.invokestatic(SHADER_CACHE, "created", MethodTypeDesc.of(createInfo, createInfo, pipeline, source, bindings));
                            applied.run();
                        }
                        code.with(element);
                    }
                }));
    }

    /**
     * Lets the shader cache answer {@code GlPipelineRecompiler.decompileShaders}, which turns a
     * pipeline's SPIR-V back into GLSL for OpenGL, and see what vanilla makes when it doesn't.
     */
    private static ClassPatch shaderCacheGlsl() {
        ClassDesc createInfo = ClassDesc.of("com.mojang.renderpearl.backend.api.BackendRenderPipeline$CreateInfo");
        ClassDesc map = ClassDesc.of("java.util.Map");
        return new ClassPatch("com.mojang.renderpearl.backend.opengl.GlPipelineRecompiler", "use GLSL from the shader cache",
                applied -> inMethod("decompileShaders", MethodTypeDesc.of(map, createInfo).descriptorString(), new CodeTransform() {
                    @Override
                    public void atStart(CodeBuilder code) {
                        Label vanilla = code.newLabel();
                        code.aload(1);
                        code.invokestatic(SHADER_CACHE, "decompiled", MethodTypeDesc.of(map, createInfo));
                        code.dup();
                        code.ifnull(vanilla);
                        code.areturn();
                        code.labelBinding(vanilla);
                        code.pop();
                        applied.run();
                    }

                    @Override
                    public void accept(CodeBuilder code, CodeElement element) {
                        if (element instanceof ReturnInstruction ret && ret.opcode() == Opcode.ARETURN) {
                            code.aload(1);
                            code.invokestatic(SHADER_CACHE, "decompiledShaders", MethodTypeDesc.of(map, map, createInfo));
                            applied.run();
                        }
                        code.with(element);
                    }
                }));
    }

    /** Tells the shader cache the reload's pipelines are compiled, at the start of {@code ShaderManager.apply}, so it can save them. */
    private static ClassPatch shaderCacheSaving() {
        return new ClassPatch("net.minecraft.client.renderer.ShaderManager", "save shaders to the shader cache",
                applied -> inMethod("apply", "(Lcom/mojang/renderpearl/api/device/GpuDevice;Lnet/minecraft/client/renderer/ShaderManager$PendingResults;)V",
                        atStart(code -> {
                            code.invokestatic(SHADER_CACHE, "reloaded", MethodTypeDesc.of(ConstantDescs.CD_void));
                            applied.run();
                        })));
    }

    /** The model cache's hooks, unless {@code -Dquench.modelCache=false} turns it off; see {@code ModelCache}. */
    private static List<ClassPatch> modelCache() {
        if ("false".equalsIgnoreCase(System.getProperty("quench.modelCache"))) {
            return List.of();
        }
        return List.of(modelCacheParsing(), modelCacheGroups(), modelCacheAtlases(), modelCacheGeometry(), modelCacheItemLayers(), modelCacheSaving());
    }

    /**
     * Lets the model cache answer {@code ModelManager.loadBlockModels}, which starts each reload's
     * model loading: a future it returns is returned, and null lets vanilla parse the models.
     */
    private static ClassPatch modelCacheParsing() {
        MethodTypeDesc method = MethodTypeDesc.of(ClassDesc.of("java.util.concurrent.CompletableFuture"),
                ClassDesc.of("net.minecraft.server.packs.resources.ResourceManager"), ClassDesc.of("java.util.concurrent.Executor"));
        return new ClassPatch("net.minecraft.client.resources.model.ModelManager", "load block models from the model cache",
                applied -> inMethod("loadBlockModels", method.descriptorString(), atStart(code -> {
                    Label vanilla = code.newLabel();
                    code.aload(0);
                    code.aload(1);
                    code.invokestatic(MODEL_CACHE, "loadBlockModels", method);
                    code.dup();
                    code.ifnull(vanilla);
                    code.areturn();
                    code.labelBinding(vanilla);
                    code.pop();
                    applied.run();
                })));
    }

    /**
     * Lets the model cache answer {@code ModelGroupCollector.build}, which works out which block
     * states look alike, and see what vanilla works out when it doesn't.
     */
    private static ClassPatch modelCacheGroups() {
        ClassDesc groups = ClassDesc.of("it.unimi.dsi.fastutil.objects.Object2IntMap");
        MethodTypeDesc method = MethodTypeDesc.of(groups, ClassDesc.of("net.minecraft.client.color.block.BlockColors"),
                ClassDesc.of("net.minecraft.client.resources.model.BlockStateModelLoader$LoadedModels"));
        return new ClassPatch("net.minecraft.client.resources.model.ModelGroupCollector", "keep block groups in the model cache",
                applied -> inMethod("build", method.descriptorString(), new CodeTransform() {
                    @Override
                    public void atStart(CodeBuilder code) {
                        Label vanilla = code.newLabel();
                        code.aload(0);
                        code.aload(1);
                        code.invokestatic(MODEL_CACHE, "modelGroups", method);
                        code.dup();
                        code.ifnull(vanilla);
                        code.areturn();
                        code.labelBinding(vanilla);
                        code.pop();
                        applied.run();
                    }

                    @Override
                    public void accept(CodeBuilder code, CodeElement element) {
                        if (element instanceof ReturnInstruction ret && ret.opcode() == Opcode.ARETURN) {
                            code.invokestatic(MODEL_CACHE, "builtModelGroups", MethodTypeDesc.of(groups, groups));
                            applied.run();
                        }
                        code.with(element);
                    }
                }));
    }

    /** Hands the model cache the block and item atlases, at the start of {@code ModelManager.loadModels}, before anything is baked. */
    private static ClassPatch modelCacheAtlases() {
        ClassDesc preparations = ClassDesc.of("net.minecraft.client.renderer.texture.SpriteLoader$Preparations");
        MethodTypeDesc method = MethodTypeDesc.of(ClassDesc.of("java.util.concurrent.CompletableFuture"), preparations, preparations,
                ClassDesc.of("net.minecraft.client.resources.model.ModelBakery"), ClassDesc.of("net.minecraft.client.renderer.block.LoadedBlockModels"),
                ClassDesc.of("it.unimi.dsi.fastutil.objects.Object2IntMap"), ClassDesc.of("net.minecraft.client.model.geom.EntityModelSet"),
                ClassDesc.of("java.util.concurrent.Executor"));
        return new ClassPatch("net.minecraft.client.resources.model.ModelManager", "check the model cache's sprites against the atlases",
                applied -> inMethod("loadModels", method.descriptorString(), atStart(code -> {
                    code.aload(0);
                    code.aload(1);
                    code.invokestatic(MODEL_CACHE, "atlases", MethodTypeDesc.of(ConstantDescs.CD_void, preparations, preparations));
                    applied.run();
                })));
    }

    /**
     * Sends a resolved model's geometry bakes through the model cache: the calls to
     * {@code UnbakedGeometry.bake} inside vanilla's own cache of one bake per model and rotation,
     * so the quads stay shared the way vanilla shares them.
     */
    private static ClassPatch modelCacheGeometry() {
        String bake = "(Lnet/minecraft/client/resources/model/sprite/TextureSlots;Lnet/minecraft/client/resources/model/ModelBaker;"
                + "Lnet/minecraft/client/renderer/block/dispatch/ModelState;Lnet/minecraft/client/resources/model/ModelDebugName;)"
                + "Lnet/minecraft/client/resources/model/geometry/QuadCollection;";
        return new ClassPatch("net.minecraft.client.resources.model.ModelDiscovery$ModelWrapper", "bake block geometry from the model cache",
                applied -> ClassTransform.transformingMethodBodies((code, element) -> {
                    if (isCall(element, "net/minecraft/client/resources/model/geometry/UnbakedGeometry", "bake", bake)) {
                        // The receiver becomes the first argument, so the operand stack is unchanged
                        code.invokestatic(MODEL_CACHE, "bake", MethodTypeDesc.ofDescriptor("(Lnet/minecraft/client/resources/model/geometry/UnbakedGeometry;" + bake.substring(1)));
                        applied.run();
                    } else {
                        code.with(element);
                    }
                }));
    }

    /**
     * Lets the model cache answer {@code ItemModelGenerator.ItemLayerKey.compute}, which bakes one
     * layer of a generated item model, and see what vanilla bakes when it doesn't.
     */
    private static ClassPatch modelCacheItemLayers() {
        ClassDesc key = ClassDesc.of("net.minecraft.client.resources.model.cuboid.ItemModelGenerator$ItemLayerKey");
        ClassDesc material = ClassDesc.of("net.minecraft.client.resources.model.sprite.Material$Baked");
        ClassDesc state = ClassDesc.of("net.minecraft.client.renderer.block.dispatch.ModelState");
        ClassDesc baker = ClassDesc.of("net.minecraft.client.resources.model.ModelBaker");
        ClassDesc quads = ClassDesc.of("net.minecraft.client.resources.model.geometry.QuadCollection");
        Consumer<CodeBuilder> loadKey = code -> {
            code.aload(0);
            code.getfield(key, "material", material);
            code.aload(0);
            code.getfield(key, "modelState", state);
            code.aload(0);
            code.getfield(key, "layerIndex", ConstantDescs.CD_int);
            code.aload(1);
        };
        return new ClassPatch("net.minecraft.client.resources.model.cuboid.ItemModelGenerator$ItemLayerKey", "bake item layers from the model cache",
                applied -> inMethod("compute", MethodTypeDesc.of(quads, baker).descriptorString(), new CodeTransform() {
                    @Override
                    public void atStart(CodeBuilder code) {
                        Label vanilla = code.newLabel();
                        loadKey.accept(code);
                        code.invokestatic(MODEL_CACHE, "itemLayer", MethodTypeDesc.of(quads, material, state, ConstantDescs.CD_int, baker));
                        code.dup();
                        code.ifnull(vanilla);
                        code.areturn();
                        code.labelBinding(vanilla);
                        code.pop();
                        applied.run();
                    }

                    @Override
                    public void accept(CodeBuilder code, CodeElement element) {
                        if (element instanceof ReturnInstruction ret && ret.opcode() == Opcode.ARETURN) {
                            loadKey.accept(code);
                            code.invokestatic(MODEL_CACHE, "bakedItemLayer", MethodTypeDesc.of(quads, quads, material, state, ConstantDescs.CD_int, baker));
                            applied.run();
                        }
                        code.with(element);
                    }
                }));
    }

    /** Tells the model cache the models are built, at the start of {@code ModelManager.apply}, so it can save them. */
    private static ClassPatch modelCacheSaving() {
        return new ClassPatch("net.minecraft.client.resources.model.ModelManager", "save models to the model cache",
                applied -> inMethod("apply", "(Lnet/minecraft/client/resources/model/ModelManager$ReloadState;)V", atStart(code -> {
                    code.invokestatic(MODEL_CACHE, "reloaded", MethodTypeDesc.of(ConstantDescs.CD_void));
                    applied.run();
                })));
    }

    /** The atlas cache's hooks, unless {@code -Dquench.atlasCache=false} turns it off; see {@code AtlasCache}. */
    private static List<ClassPatch> atlasCache() {
        if ("false".equalsIgnoreCase(System.getProperty("quench.atlasCache"))) {
            return List.of();
        }
        return List.of(atlasCacheSprites(), atlasCacheLoading());
    }

    /** Hands each new sprite and what it was made from to the atlas cache, at the end of its constructor. */
    private static ClassPatch atlasCacheSprites() {
        ClassDesc contents = ClassDesc.of("net.minecraft.client.renderer.texture.SpriteContents");
        ClassDesc identifier = ClassDesc.of("net.minecraft.resources.Identifier");
        ClassDesc frameSize = ClassDesc.of("net.minecraft.client.resources.metadata.animation.FrameSize");
        ClassDesc image = ClassDesc.of("com.mojang.blaze3d.platform.NativeImage");
        ClassDesc optional = ClassDesc.of("java.util.Optional");
        ClassDesc list = ClassDesc.of("java.util.List");
        MethodTypeDesc constructor = MethodTypeDesc.of(ConstantDescs.CD_void, identifier, frameSize, image, optional, list, optional);
        return new ClassPatch("net.minecraft.client.renderer.texture.SpriteContents", "let the atlas cache record sprites",
                applied -> inMethod("<init>", constructor.descriptorString(), (code, element) -> {
                    if (element instanceof ReturnInstruction ret && ret.opcode() == Opcode.RETURN) {
                        for (int slot = 0; slot <= 6; slot++) {
                            code.aload(slot);
                        }
                        code.invokestatic(ATLAS_CACHE, "created", MethodTypeDesc.of(ConstantDescs.CD_void, contents, identifier, frameSize, image, optional, list, optional));
                        applied.run();
                    }
                    code.with(element);
                }));
    }

    /**
     * Lets the atlas cache answer {@code SpriteLoader.loadAndStitch} first: a future it returns is
     * returned, and null lets vanilla's code carry on.
     */
    private static ClassPatch atlasCacheLoading() {
        ClassDesc loader = ClassDesc.of("net.minecraft.client.renderer.texture.SpriteLoader");
        ClassDesc future = ClassDesc.of("java.util.concurrent.CompletableFuture");
        MethodTypeDesc method = MethodTypeDesc.of(future, ClassDesc.of("net.minecraft.server.packs.resources.ResourceManager"),
                ClassDesc.of("net.minecraft.resources.Identifier"), ConstantDescs.CD_int, ClassDesc.of("java.util.concurrent.Executor"),
                ClassDesc.of("java.util.Set"));
        return new ClassPatch("net.minecraft.client.renderer.texture.SpriteLoader", "load atlases' sprites from the atlas cache",
                applied -> inMethod("loadAndStitch", method.descriptorString(), atStart(code -> {
                    Label vanilla = code.newLabel();
                    code.aload(0);
                    code.aload(1);
                    code.aload(2);
                    code.iload(3);
                    code.aload(4);
                    code.aload(5);
                    code.invokestatic(ATLAS_CACHE, "loadAndStitch", method.insertParameterTypes(0, loader));
                    code.dup();
                    code.ifnull(vanilla);
                    code.areturn();
                    code.labelBinding(vanilla);
                    code.pop();
                    applied.run();
                })));
    }

    static List<ClassPatch> server() {
        List<ClassPatch> patches = new ArrayList<>(List.of(modRegistration(), modEntrypoints(), modEntityTypes(), modPacks(), quenchCommands()));
        patches.addAll(crashReports());
        patches.addAll(anneal());
        patches.addAll(fastStartup(false));
        patches.add(serverBrand());
        return List.copyOf(patches);
    }

    /**
     * Lets Quench name the mod a crash points at: as each crash report is made, and in the header
     * of the report's text; see {@code QuenchCrashes}.
     */
    private static List<ClassPatch> crashReports() {
        ClassDesc report = ClassDesc.of("net.minecraft.CrashReport");
        ClassDesc list = ClassDesc.of("java.util.List");
        ClassPatch made = new ClassPatch("net.minecraft.CrashReport", "work out which mod a crash points at",
                applied -> inMethod("<init>", "(Ljava/lang/String;Ljava/lang/Throwable;)V", (code, element) -> {
                    if (element instanceof ReturnInstruction ret && ret.opcode() == Opcode.RETURN) {
                        code.aload(0);
                        code.invokestatic(QUENCH_CRASHES, "onCrashReport", MethodTypeDesc.of(ConstantDescs.CD_void, report));
                        applied.run();
                    }
                    code.with(element);
                }));
        ClassPatch header = new ClassPatch("net.minecraft.CrashReport", "name the mod at the top of crash reports",
                applied -> inMethod("getFriendlyReport", "(Lnet/minecraft/ReportType;Ljava/util/List;)Ljava/lang/String;", atStart(code -> {
                    code.aload(0);
                    code.aload(2);
                    code.invokestatic(QUENCH_CRASHES, "headerLines", MethodTypeDesc.of(list, report, list));
                    code.astore(2);
                    applied.run();
                })));
        return List.of(made, header);
    }

    /**
     * Shows Quench's crash window as the client exits from a crash, once the report is saved: at
     * the end of {@code saveReportAndShutdownSoundManager}, which both of the client's ways out of
     * a crash go through, the one at startup and the render loop's.
     */
    private static ClassPatch crashWindow() {
        ClassDesc file = ClassDesc.of("java.io.File");
        ClassDesc report = ClassDesc.of("net.minecraft.CrashReport");
        return new ClassPatch("net.minecraft.client.Minecraft", "show Quench's crash window",
                applied -> inMethod("saveReportAndShutdownSoundManager", "(Lnet/minecraft/client/Minecraft;Ljava/io/File;Lnet/minecraft/CrashReport;I)I",
                        (code, element) -> {
                            if (element instanceof ReturnInstruction ret && ret.opcode() == Opcode.IRETURN) {
                                code.aload(1);
                                code.aload(2);
                                code.invokestatic(QUENCH_CRASHES, "onClientCrash", MethodTypeDesc.of(ConstantDescs.CD_void, file, report));
                                applied.run();
                            }
                            code.with(element);
                        }));
    }

    /**
     * Gives every resource and data pack repository a source for mods' packs, at the start of the
     * {@code PackRepository} constructor, before it keeps its sources; see {@code ModPacks}.
     */
    private static ClassPatch modPacks() {
        ClassDesc sources = ClassDesc.of("net.minecraft.server.packs.repository.RepositorySource").arrayType();
        return new ClassPatch("net.minecraft.server.packs.repository.PackRepository", "load mods' assets and data as packs",
                applied -> inMethod("<init>", MethodTypeDesc.of(ConstantDescs.CD_void, sources).descriptorString(), atStart(code -> {
                    code.aload(1);
                    code.invokestatic(MOD_PACKS, "withMods", MethodTypeDesc.of(sources, sources));
                    code.astore(1);
                    applied.run();
                })));
    }

    /**
     * Adds Quench's own commands, such as {@code /quench leftovers}, when Minecraft sets up its
     * commands: at the end of the {@code Commands} constructor, after vanilla's are registered.
     */
    private static ClassPatch quenchCommands() {
        ClassDesc commands = ClassDesc.of("net.minecraft.commands.Commands");
        ClassDesc selection = ClassDesc.of("net.minecraft.commands.Commands$CommandSelection");
        ClassDesc context = ClassDesc.of("net.minecraft.commands.CommandBuildContext");
        return new ClassPatch("net.minecraft.commands.Commands", "add Quench's commands",
                applied -> inMethod("<init>", MethodTypeDesc.of(ConstantDescs.CD_void, selection, context).descriptorString(), (code, element) -> {
                    if (element instanceof ReturnInstruction ret && ret.opcode() == Opcode.RETURN) {
                        code.aload(0);
                        code.aload(1);
                        code.aload(2);
                        code.invokestatic(QUENCH_COMMANDS, "register", MethodTypeDesc.of(ConstantDescs.CD_void, commands, selection, context));
                        applied.run();
                    }
                    code.with(element);
                }));
    }

    /**
     * Skips vanilla's data fixer lookup when a mod builds an entity type, which can only fail and
     * log an error; see {@code DataFixerChecks}.
     */
    private static ClassPatch modEntityTypes() {
        String descriptor = "(Lcom/mojang/datafixers/DSL$TypeReference;Ljava/lang/String;)Lcom/mojang/datafixers/types/Type;";
        return new ClassPatch("net.minecraft.world.entity.EntityType$Builder", "skip data fixer checks for mods' entity types",
                applied -> inMethod("build", "(Lnet/minecraft/resources/ResourceKey;)Lnet/minecraft/world/entity/EntityType;", (code, element) -> {
                    if (isCall(element, "net/minecraft/util/Util", "fetchChoiceType", descriptor)) {
                        code.invokestatic(DATA_FIXER_CHECKS, "fetchChoiceType", MethodTypeDesc.ofDescriptor(descriptor));
                        applied.run();
                    } else {
                        code.with(element);
                    }
                }));
    }

    /** Anneal's hooks, unless {@code -Dquench.anneal=false} turns it off and leaves vanilla's behavior. */
    private static List<ClassPatch> anneal() {
        if ("false".equalsIgnoreCase(System.getProperty("quench.anneal"))) {
            return List.of();
        }
        return List.of(annealChunks(), annealBackups(),
                annealItems("net.minecraft.world.item.ItemStack"), annealItems("net.minecraft.world.item.ItemStackTemplate"),
                annealEntities());
    }

    /**
     * Registers Quench's content and runs mod main entrypoints just before Minecraft freezes its
     * built-in registries: vanilla's blocks and items exist by then, and mods can still add theirs.
     */
    private static ClassPatch modRegistration() {
        return new ClassPatch("net.minecraft.core.registries.BuiltInRegistries", "let mods register content before the registries freeze",
                applied -> inMethod("bootStrap", "()V", (code, element) -> {
                    if (isCall(element, "net/minecraft/core/registries/BuiltInRegistries", "freeze", "()V")) {
                        code.invokestatic(MODS, "onRegistries", MethodTypeDesc.of(ConstantDescs.CD_void));
                        applied.run();
                    }
                    code.with(element);
                }));
    }

    /**
     * Runs the side's entrypoints when {@code Bootstrap.bootStrap()} returns. Both mains call it
     * early, before the window opens or the server starts.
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
     * Hands each saved chunk's NBT to Anneal before Minecraft reads it, after Minecraft has
     * upgraded it to the current format, so blocks from removed mods become placeholders.
     */
    private static ClassPatch annealChunks() {
        String descriptor = "(Lnet/minecraft/world/level/LevelHeightAccessor;Lnet/minecraft/world/level/chunk/PalettedContainerFactory;"
                + "Lnet/minecraft/nbt/CompoundTag;)Lnet/minecraft/world/level/chunk/storage/SerializableChunkData;";
        return new ClassPatch("net.minecraft.world.level.chunk.storage.SerializableChunkData", "keep blocks from removed mods as placeholders",
                applied -> inMethod("parse", descriptor, atStart(code -> {
                    code.aload(2);
                    code.invokestatic(ANNEAL, "onChunkLoad", MethodTypeDesc.of(ConstantDescs.CD_void, ClassDesc.of("net.minecraft.nbt.CompoundTag")));
                    applied.run();
                })));
    }

    /** Lets Anneal back up the world before any of it loads, if the mod list changed since last time. */
    private static ClassPatch annealBackups() {
        ClassDesc server = ClassDesc.of("net.minecraft.server.MinecraftServer");
        ClassDesc storage = ClassDesc.of("net.minecraft.world.level.storage.LevelStorageSource$LevelStorageAccess");
        return new ClassPatch("net.minecraft.server.MinecraftServer", "back up worlds when the mod list changes",
                applied -> inMethod("loadLevel", "()V", atStart(code -> {
                    code.aload(0);
                    code.aload(0);
                    code.getfield(server, "storageSource", storage);
                    code.invokestatic(ANNEAL, "beforeWorldLoads", MethodTypeDesc.of(ConstantDescs.CD_void, server, storage));
                    applied.run();
                })));
    }

    /**
     * Passes the codec a class reads saved item stacks with through Anneal as the class sets it up,
     * so items from removed mods become placeholders. {@code ItemStack}'s reads containers,
     * inventories and item entities; {@code ItemStackTemplate}'s reads items inside other items,
     * such as a shulker box's contents. Everything built from the codec afterwards gets the wrapped one.
     */
    private static ClassPatch annealItems(String className) {
        String owner = className.replace('.', '/');
        ClassDesc mapCodec = ClassDesc.of("com.mojang.serialization.MapCodec");
        return new ClassPatch(className, "keep items from removed mods as placeholders",
                applied -> inMethod("<clinit>", "()V", (code, element) -> {
                    if (element instanceof FieldInstruction field && field.opcode() == Opcode.PUTSTATIC
                            && field.owner().asInternalName().equals(owner) && field.name().equalsString("MAP_CODEC")) {
                        code.invokestatic(ITEM_PLACEHOLDERS, "wrap", MethodTypeDesc.of(mapCodec, mapCodec));
                        applied.run();
                    }
                    code.with(element);
                }));
    }

    /**
     * Lets Anneal swap the data a saved entity is created from, at the start of the method every
     * saved entity is created through, so entities from removed mods become placeholders.
     */
    private static ClassPatch annealEntities() {
        ClassDesc input = ClassDesc.of("net.minecraft.world.level.storage.ValueInput");
        ClassDesc level = ClassDesc.of("net.minecraft.world.level.Level");
        ClassDesc request = ClassDesc.of("net.minecraft.world.entity.EntitySpawnRequest");
        return new ClassPatch("net.minecraft.world.entity.EntityType", "keep entities from removed mods as placeholders",
                applied -> inMethod("create", MethodTypeDesc.of(ClassDesc.of("java.util.Optional"), input, level, request).descriptorString(),
                        atStart(code -> {
                            code.aload(0);
                            code.aload(1);
                            code.aload(2);
                            code.invokestatic(ENTITY_PLACEHOLDERS, "onEntityLoad", MethodTypeDesc.of(input, input, level, request));
                            code.astore(0);
                            applied.run();
                        })));
    }

    /** Adds code at the start of a method and leaves the rest as it is. */
    private static CodeTransform atStart(Consumer<CodeBuilder> start) {
        return new CodeTransform() {
            @Override
            public void atStart(CodeBuilder code) {
                start.accept(code);
            }

            @Override
            public void accept(CodeBuilder code, CodeElement element) {
                code.with(element);
            }
        };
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
