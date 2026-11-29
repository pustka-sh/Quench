package sh.pustka.quench.launch;

import static sh.pustka.quench.launch.GamePatches.atStart;
import static sh.pustka.quench.launch.GamePatches.inMethod;

import java.lang.classfile.Label;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.List;

/**
 * One-click joining's changes to vanilla: a server sends its manifest and puts a summary in its
 * status responses, and a client reads both, then stops a join its mods don't match. The hooks are
 * in {@code sh.pustka.quench.impl.join}. {@code -Dquench.join=false} leaves all of them out.
 */
final class JoinPatches {
    private static final ClassDesc JOIN_SERVER = ClassDesc.of("sh.pustka.quench.impl.join.JoinServer");
    private static final ClassDesc JOIN_CLIENT = ClassDesc.of("sh.pustka.quench.impl.join.JoinClient");
    private static final ClassDesc STATUS_SUMMARY = ClassDesc.of("sh.pustka.quench.impl.join.StatusSummary");
    private static final ClassDesc CODEC = ClassDesc.of("com.mojang.serialization.Codec");
    private static final ClassDesc CONNECTION = ClassDesc.of("net.minecraft.network.Connection");
    private static final ClassDesc SERVER_DATA = ClassDesc.of("net.minecraft.client.multiplayer.ServerData");
    private static final ClassDesc SCREEN = ClassDesc.of("net.minecraft.client.gui.screens.Screen");
    private static final ClassDesc CLIENT_LISTENER = ClassDesc.of("net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl");

    private JoinPatches() {
    }

    static boolean enabled() {
        return !"false".equalsIgnoreCase(System.getProperty("quench.join"));
    }

    static List<ClassPatch> server() {
        return enabled() ? List.of(statusCodec(), sendManifest()) : List.of();
    }

    /** The client runs singleplayer's server too, which LAN players join. */
    static List<ClassPatch> client() {
        if (!enabled()) {
            return List.of();
        }
        List<ClassPatch> patches = new ArrayList<>(server());
        patches.addAll(List.of(statusReceived(), configurationPayload(), disconnectScreen()));
        return List.copyOf(patches);
    }

    /** In {@code ServerStatus}'s static initializer: its codec is wrapped as it's stored, so it carries Quench's summary. */
    private static ClassPatch statusCodec() {
        return new ClassPatch("net.minecraft.network.protocol.status.ServerStatus", "carry Quench's summary in status responses",
                applied -> inMethod("<clinit>", "()V", (code, element) -> {
                    if (element instanceof FieldInstruction field && field.opcode() == Opcode.PUTSTATIC && field.name().equalsString("CODEC")
                            && field.owner().asInternalName().equals("net/minecraft/network/protocol/status/ServerStatus")) {
                        code.invokestatic(STATUS_SUMMARY, "wrap", MethodTypeDesc.of(CODEC, CODEC));
                        applied.run();
                    }
                    code.with(element);
                }));
    }

    /** At the start of the server's {@code startConfiguration}: the manifest goes before anything else. */
    private static ClassPatch sendManifest() {
        ClassDesc listener = ClassDesc.of("net.minecraft.server.network.ServerConfigurationPacketListenerImpl");
        ClassDesc common = ClassDesc.of("net.minecraft.server.network.ServerCommonPacketListenerImpl");
        return new ClassPatch("net.minecraft.server.network.ServerConfigurationPacketListenerImpl", "send joining players the mods they need",
                applied -> inMethod("startConfiguration", "()V", atStart(code -> {
                    code.aload(0);
                    code.aload(0);
                    code.getfield(common, "connection", CONNECTION);
                    code.invokestatic(JOIN_SERVER, "startConfiguration", MethodTypeDesc.of(ConstantDescs.CD_void, listener, CONNECTION));
                    applied.run();
                })));
    }

    /**
     * At each return from the server list's {@code handleStatusResponse}, once vanilla has filled
     * in the entry: Quench's summary is kept with the entry and shown in its tooltip.
     */
    private static ClassPatch statusReceived() {
        ClassDesc pinger = ClassDesc.of("net.minecraft.client.multiplayer.ServerStatusPinger$1");
        ClassDesc packet = ClassDesc.of("net.minecraft.network.protocol.status.ClientboundStatusResponsePacket");
        return new ClassPatch("net.minecraft.client.multiplayer.ServerStatusPinger$1", "show a Quench server's mods in the server list",
                applied -> inMethod("handleStatusResponse", "(Lnet/minecraft/network/protocol/status/ClientboundStatusResponsePacket;)V",
                        (code, element) -> {
                            if (element instanceof ReturnInstruction) {
                                code.aload(0);
                                code.getfield(pinger, "val$data", SERVER_DATA);
                                code.aload(1);
                                code.invokestatic(JOIN_CLIENT, "statusReceived", MethodTypeDesc.of(ConstantDescs.CD_void, SERVER_DATA, packet));
                                applied.run();
                            }
                            code.with(element);
                        }));
    }

    /**
     * At the start of the client's configuration-phase {@code handleCustomPayload}, on its main
     * thread: the server's manifest is checked against the game's mods, and vanilla's warning for
     * a payload it doesn't know skipped.
     */
    private static ClassPatch configurationPayload() {
        ClassDesc payload = ClassDesc.of("net.minecraft.network.protocol.common.custom.CustomPacketPayload");
        return new ClassPatch("net.minecraft.client.multiplayer.ClientConfigurationPacketListenerImpl", "check a server's mods as the game joins it",
                applied -> inMethod("handleCustomPayload", "(Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload;)V",
                        atStart(code -> {
                            Label vanilla = code.newLabel();
                            code.aload(0);
                            code.aload(0);
                            code.getfield(CLIENT_LISTENER, "connection", CONNECTION);
                            code.aload(0);
                            code.getfield(CLIENT_LISTENER, "serverData", SERVER_DATA);
                            code.aload(1);
                            code.invokestatic(JOIN_CLIENT, "configurationPayload",
                                    MethodTypeDesc.of(ConstantDescs.CD_boolean, CLIENT_LISTENER, CONNECTION, SERVER_DATA, payload));
                            code.ifeq(vanilla);
                            code.return_();
                            code.labelBinding(vanilla);
                            applied.run();
                        })));
    }

    /**
     * At the start of {@code createDisconnectScreen}: when the join stopped for mods, Quench's
     * screen, which lists them, comes up instead of vanilla's "Connection lost".
     */
    private static ClassPatch disconnectScreen() {
        ClassDesc details = ClassDesc.of("net.minecraft.network.DisconnectionDetails");
        return new ClassPatch("net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl", "show the mods a server needs after leaving it for them",
                applied -> inMethod("createDisconnectScreen", "(Lnet/minecraft/network/DisconnectionDetails;)Lnet/minecraft/client/gui/screens/Screen;",
                        atStart(code -> {
                            Label vanilla = code.newLabel();
                            code.aload(0);
                            code.aload(0);
                            code.getfield(CLIENT_LISTENER, "postDisconnectScreen", SCREEN);
                            code.aload(1);
                            code.invokestatic(JOIN_CLIENT, "disconnectScreen", MethodTypeDesc.of(SCREEN, CLIENT_LISTENER, SCREEN, details));
                            code.dup();
                            code.ifnull(vanilla);
                            code.areturn();
                            code.labelBinding(vanilla);
                            code.pop();
                            applied.run();
                        })));
    }
}
