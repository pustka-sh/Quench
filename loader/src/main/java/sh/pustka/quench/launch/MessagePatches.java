package sh.pustka.quench.launch;

import static sh.pustka.quench.launch.GamePatches.atStart;
import static sh.pustka.quench.launch.GamePatches.inMethod;

import java.lang.classfile.Label;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.List;

/**
 * Where mods' messages go through Minecraft's networking, as its own custom payloads do: each
 * direction's payload codec finds a mod's type by id, and each side hands a mod's message to the
 * type's handler. The hooks are in {@code sh.pustka.quench.impl.net.Messages}.
 */
final class MessagePatches {
    private static final ClassDesc MESSAGES = ClassDesc.of("sh.pustka.quench.impl.net.Messages");
    private static final ClassDesc PAYLOAD = ClassDesc.of("net.minecraft.network.protocol.common.custom.CustomPacketPayload");

    private MessagePatches() {
    }

    /** The client runs singleplayer's server too, so it gets the server's hook as well. */
    static List<ClassPatch> client() {
        return List.of(codec(), clientReceive(), serverReceive());
    }

    static List<ClassPatch> server() {
        return List.of(codec(), serverReceive());
    }

    /**
     * At the start of {@code CustomPacketPayload.codec(FallbackProvider, List)}, which builds the
     * payload codec for each direction: the fallback it's given, for ids nobody knows, is wrapped so
     * mods' message types come first.
     */
    private static ClassPatch codec() {
        ClassDesc fallback = ClassDesc.of("net.minecraft.network.protocol.common.custom.CustomPacketPayload$FallbackProvider");
        return new ClassPatch("net.minecraft.network.protocol.common.custom.CustomPacketPayload", "find mods' message types by id",
                applied -> inMethod("codec",
                        "(Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload$FallbackProvider;Ljava/util/List;)Lnet/minecraft/network/codec/StreamCodec;",
                        atStart(code -> {
                            code.aload(0);
                            code.invokestatic(MESSAGES, "withModMessages", MethodTypeDesc.of(fallback, fallback));
                            code.astore(0);
                            applied.run();
                        })));
    }

    /** At the start of the client's {@code handleCustomPayload}, on its main thread: a mod's message is handed over, and vanilla's warning skipped. */
    private static ClassPatch clientReceive() {
        return new ClassPatch("net.minecraft.client.multiplayer.ClientPacketListener", "hand mods' messages to the client",
                applied -> inMethod("handleCustomPayload", "(Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload;)V",
                        atStart(code -> {
                            Label vanilla = code.newLabel();
                            code.aload(1);
                            code.invokestatic(MESSAGES, "clientReceived", MethodTypeDesc.of(ConstantDescs.CD_boolean, PAYLOAD));
                            code.ifeq(vanilla);
                            code.return_();
                            code.labelBinding(vanilla);
                            applied.run();
                        })));
    }

    /** At the start of the server's {@code handleCustomPayload}, which is empty in vanilla. */
    private static ClassPatch serverReceive() {
        ClassDesc listener = ClassDesc.of("net.minecraft.server.network.ServerGamePacketListenerImpl");
        ClassDesc packet = ClassDesc.of("net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket");
        return new ClassPatch("net.minecraft.server.network.ServerGamePacketListenerImpl", "hand mods' messages to the server",
                applied -> inMethod("handleCustomPayload", "(Lnet/minecraft/network/protocol/common/ServerboundCustomPayloadPacket;)V",
                        atStart(code -> {
                            code.aload(0);
                            code.aload(1);
                            code.invokestatic(MESSAGES, "serverReceived", MethodTypeDesc.of(ConstantDescs.CD_void, listener, packet));
                            applied.run();
                        })));
    }
}
