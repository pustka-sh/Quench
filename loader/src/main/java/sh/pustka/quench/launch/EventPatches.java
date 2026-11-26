package sh.pustka.quench.launch;

import static sh.pustka.quench.launch.GamePatches.atStart;
import static sh.pustka.quench.launch.GamePatches.inMethod;
import static sh.pustka.quench.launch.GamePatches.isCall;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Label;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Where Quench's events fire in vanilla code. Each hook calls a static method in
 * {@code sh.pustka.quench.impl.event}, which returns at once while nobody listens: after the JIT
 * inlines it, a field read and a branch.
 */
final class EventPatches {
    private static final ClassDesc SERVER_HOOKS = ClassDesc.of("sh.pustka.quench.impl.event.ServerHooks");
    private static final ClassDesc INTERACTION_HOOKS = ClassDesc.of("sh.pustka.quench.impl.event.InteractionHooks");
    private static final ClassDesc ENTITY_HOOKS = ClassDesc.of("sh.pustka.quench.impl.event.EntityHooks");
    private static final ClassDesc CLIENT_HOOKS = ClassDesc.of("sh.pustka.quench.impl.event.ClientHooks");
    private static final ClassDesc SERVER = ClassDesc.of("net.minecraft.server.MinecraftServer");
    private static final ClassDesc SERVER_LEVEL = ClassDesc.of("net.minecraft.server.level.ServerLevel");
    private static final ClassDesc SERVER_PLAYER = ClassDesc.of("net.minecraft.server.level.ServerPlayer");
    private static final ClassDesc LEVEL = ClassDesc.of("net.minecraft.world.level.Level");
    private static final ClassDesc ITEM_STACK = ClassDesc.of("net.minecraft.world.item.ItemStack");
    private static final ClassDesc HAND = ClassDesc.of("net.minecraft.world.InteractionHand");
    private static final ClassDesc RESULT = ClassDesc.of("net.minecraft.world.InteractionResult");
    private static final ClassDesc BLOCK = ClassDesc.of("net.minecraft.world.level.block.Block");
    private static final ClassDesc BLOCK_POS = ClassDesc.of("net.minecraft.core.BlockPos");
    private static final ClassDesc BLOCK_STATE = ClassDesc.of("net.minecraft.world.level.block.state.BlockState");

    private EventPatches() {
    }

    /** Server events fire on singleplayer's built-in server too, so the client gets them, plus its own. */
    static List<ClassPatch> client() {
        List<ClassPatch> patches = new ArrayList<>(server());
        ClassDesc minecraft = ClassDesc.of("net.minecraft.client.Minecraft");
        patches.add(startAndEnd("net.minecraft.client.Minecraft", "tick", "()V", "fire client tick events",
                code -> {
                    code.aload(0);
                    code.invokestatic(CLIENT_HOOKS, "tickStart", MethodTypeDesc.of(ConstantDescs.CD_void, minecraft));
                },
                code -> {
                    code.aload(0);
                    code.invokestatic(CLIENT_HOOKS, "tickEnd", MethodTypeDesc.of(ConstantDescs.CD_void, minecraft));
                }));
        ClassDesc clientLevel = ClassDesc.of("net.minecraft.client.multiplayer.ClientLevel");
        patches.add(new ClassPatch("net.minecraft.client.Minecraft", "fire client world events",
                applied -> inMethod("updateLevelInEngines", "(Lnet/minecraft/client/multiplayer/ClientLevel;Z)V", atStart(code -> {
                    code.aload(1);
                    code.invokestatic(CLIENT_HOOKS, "levelChanging", MethodTypeDesc.of(ConstantDescs.CD_void, clientLevel));
                    applied.run();
                }))));
        return List.copyOf(patches);
    }

    static List<ClassPatch> server() {
        List<ClassPatch> patches = new ArrayList<>();
        MethodTypeDesc ofServer = MethodTypeDesc.of(ConstantDescs.CD_void, SERVER);
        patches.add(new ClassPatch("net.minecraft.server.MinecraftServer", "fire the server starting event",
                applied -> inMethod("loadLevel", "()V", atStart(code -> {
                    code.aload(0);
                    code.invokestatic(SERVER_HOOKS, "starting", ofServer);
                    applied.run();
                }))));
        patches.add(serverStarted());
        patches.add(startAndEnd("net.minecraft.server.MinecraftServer", "stopServer", "()V", "fire server stopping events",
                code -> {
                    code.aload(0);
                    code.invokestatic(SERVER_HOOKS, "stopping", ofServer);
                },
                code -> {
                    code.aload(0);
                    code.invokestatic(SERVER_HOOKS, "stopped", ofServer);
                }));
        patches.add(startAndEnd("net.minecraft.server.MinecraftServer", "tickServer", "(Ljava/util/function/BooleanSupplier;)V",
                "fire server tick events",
                code -> {
                    code.aload(0);
                    code.invokestatic(SERVER_HOOKS, "tickStart", ofServer);
                },
                code -> {
                    code.aload(0);
                    code.invokestatic(SERVER_HOOKS, "tickEnd", ofServer);
                }));
        MethodTypeDesc ofLevel = MethodTypeDesc.of(ConstantDescs.CD_void, SERVER_LEVEL);
        patches.add(startAndEnd("net.minecraft.server.level.ServerLevel", "tick", "(Ljava/util/function/BooleanSupplier;)V",
                "fire world tick events",
                code -> {
                    code.aload(0);
                    code.invokestatic(SERVER_HOOKS, "worldTickStart", ofLevel);
                },
                code -> {
                    code.aload(0);
                    code.invokestatic(SERVER_HOOKS, "worldTickEnd", ofLevel);
                }));
        MethodTypeDesc ofPlayer = MethodTypeDesc.of(ConstantDescs.CD_void, SERVER_PLAYER);
        patches.add(new ClassPatch("net.minecraft.server.players.PlayerList", "fire the player join event",
                applied -> inMethod("placeNewPlayer",
                        "(Lnet/minecraft/network/Connection;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/server/network/CommonListenerCookie;)V",
                        beforeReturns(code -> {
                            code.aload(2);
                            code.invokestatic(SERVER_HOOKS, "join", ofPlayer);
                        }, applied))));
        patches.add(new ClassPatch("net.minecraft.server.players.PlayerList", "fire the player leave event",
                applied -> inMethod("remove", "(Lnet/minecraft/server/level/ServerPlayer;)V", atStart(code -> {
                    code.aload(1);
                    code.invokestatic(SERVER_HOOKS, "leave", ofPlayer);
                    applied.run();
                }))));
        patches.add(blockBreak());
        patches.add(useHook("useItemOn",
                MethodTypeDesc.of(RESULT, SERVER_PLAYER, LEVEL, ITEM_STACK, HAND, ClassDesc.of("net.minecraft.world.phys.BlockHitResult")),
                "fire the block use event"));
        patches.add(useHook("useItem", MethodTypeDesc.of(RESULT, SERVER_PLAYER, LEVEL, ITEM_STACK, HAND), "fire the item use event"));
        patches.add(entityDeath());
        return List.copyOf(patches);
    }

    /**
     * Right after {@code runServer}'s call to {@code initServer} succeeds: the boolean it returned
     * is checked without being taken off the stack, so vanilla's own check that follows sees it.
     */
    private static ClassPatch serverStarted() {
        return new ClassPatch("net.minecraft.server.MinecraftServer", "fire the server started event",
                applied -> inMethod("runServer", "()V", new CodeTransform() {
                    private boolean done;

                    @Override
                    public void accept(CodeBuilder code, CodeElement element) {
                        code.with(element);
                        if (!done && isCall(element, "net/minecraft/server/MinecraftServer", "initServer", "()Z")) {
                            Label failed = code.newLabel();
                            code.dup();
                            code.ifeq(failed);
                            code.aload(0);
                            code.invokestatic(SERVER_HOOKS, "started", MethodTypeDesc.of(ConstantDescs.CD_void, SERVER));
                            code.labelBinding(failed);
                            done = true;
                            applied.run();
                        }
                    }
                }));
    }

    /**
     * In {@code ServerPlayerGameMode.destroyBlock}, both of its calls to the broken block go through
     * Quench: {@code playerWillDestroy}, made after vanilla's checks, fires the cancellable break
     * event, and {@code destroy}, made once the block is gone, the broken event. A null from the
     * first means a listener cancelled, and the method returns false as when vanilla refuses a
     * break. Both changes are made together or not at all.
     */
    private static ClassPatch blockBreak() {
        ClassDesc player = ClassDesc.of("net.minecraft.world.entity.player.Player");
        ClassDesc accessor = ClassDesc.of("net.minecraft.world.level.LevelAccessor");
        String willDestroy = "(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;"
                + "Lnet/minecraft/world/entity/player/Player;)Lnet/minecraft/world/level/block/state/BlockState;";
        String destroy = "(Lnet/minecraft/world/level/LevelAccessor;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)V";
        return new ClassPatch("net.minecraft.server.level.ServerPlayerGameMode", "fire block break events",
                applied -> inMethod("destroyBlock", "(Lnet/minecraft/core/BlockPos;)Z", new CodeTransform() {
                    private boolean breaking;
                    private boolean broken;

                    @Override
                    public void accept(CodeBuilder code, CodeElement element) {
                        if (!breaking && isCall(element, "net/minecraft/world/level/block/Block", "playerWillDestroy", willDestroy)) {
                            // The receiver becomes the first argument, so the operand stack is unchanged
                            code.invokestatic(INTERACTION_HOOKS, "playerWillDestroy", MethodTypeDesc.of(BLOCK_STATE, BLOCK, LEVEL, BLOCK_POS, BLOCK_STATE, player));
                            Label going = code.newLabel();
                            code.dup();
                            code.ifnonnull(going);
                            code.pop();
                            code.iconst_0();
                            code.ireturn();
                            code.labelBinding(going);
                            breaking = true;
                        } else if (!broken && isCall(element, "net/minecraft/world/level/block/Block", "destroy", destroy)) {
                            code.invokestatic(INTERACTION_HOOKS, "destroyed", MethodTypeDesc.of(ConstantDescs.CD_void, BLOCK, accessor, BLOCK_POS, BLOCK_STATE));
                            broken = true;
                        } else {
                            code.with(element);
                        }
                    }

                    @Override
                    public void atEnd(CodeBuilder code) {
                        if (breaking && broken) {
                            applied.run();
                        }
                    }
                }));
    }

    /**
     * At the start of one of {@code ServerPlayerGameMode}'s use methods, whose arguments the hook
     * takes as they are: a result from it is returned, and null lets vanilla's code run.
     */
    private static ClassPatch useHook(String method, MethodTypeDesc type, String description) {
        return new ClassPatch("net.minecraft.server.level.ServerPlayerGameMode", description,
                applied -> inMethod(method, type.descriptorString(), atStart(code -> {
                    for (int i = 0; i < type.parameterCount(); i++) {
                        code.aload(i + 1);
                    }
                    code.invokestatic(INTERACTION_HOOKS, method, type);
                    Label vanilla = code.newLabel();
                    code.dup();
                    code.ifnull(vanilla);
                    code.areturn();
                    code.labelBinding(vanilla);
                    code.pop();
                    applied.run();
                })));
    }

    /**
     * In {@code LivingEntity.die}, right after its first statement inside the check that the entity
     * isn't dead or removed already, which asks the damage source for its entity. The hook takes the
     * entity and the source, and leaves the stack as it was.
     */
    private static ClassPatch entityDeath() {
        ClassDesc living = ClassDesc.of("net.minecraft.world.entity.LivingEntity");
        ClassDesc source = ClassDesc.of("net.minecraft.world.damagesource.DamageSource");
        return new ClassPatch("net.minecraft.world.entity.LivingEntity", "fire the entity death event",
                applied -> inMethod("die", "(Lnet/minecraft/world/damagesource/DamageSource;)V", new CodeTransform() {
                    private boolean done;

                    @Override
                    public void accept(CodeBuilder code, CodeElement element) {
                        code.with(element);
                        if (!done && isCall(element, "net/minecraft/world/damagesource/DamageSource", "getEntity",
                                "()Lnet/minecraft/world/entity/Entity;")) {
                            code.aload(0);
                            code.aload(1);
                            code.invokestatic(ENTITY_HOOKS, "dying", MethodTypeDesc.of(ConstantDescs.CD_void, living, source));
                            done = true;
                            applied.run();
                        }
                    }
                }));
    }

    /** Code at the start of a method and before each of its returns, so every run that starts also ends. */
    private static ClassPatch startAndEnd(String className, String method, String descriptor, String description,
                                          Consumer<CodeBuilder> start, Consumer<CodeBuilder> end) {
        return new ClassPatch(className, description, applied -> inMethod(method, descriptor, new CodeTransform() {
            private boolean ends;

            @Override
            public void atStart(CodeBuilder code) {
                start.accept(code);
            }

            @Override
            public void accept(CodeBuilder code, CodeElement element) {
                if (element instanceof ReturnInstruction) {
                    end.accept(code);
                    if (!ends) {
                        ends = true;
                        applied.run();
                    }
                }
                code.with(element);
            }
        }));
    }

    /** Code before each of a method's returns. */
    private static CodeTransform beforeReturns(Consumer<CodeBuilder> end, Runnable applied) {
        return (code, element) -> {
            if (element instanceof ReturnInstruction) {
                end.accept(code);
                applied.run();
            }
            code.with(element);
        };
    }
}
