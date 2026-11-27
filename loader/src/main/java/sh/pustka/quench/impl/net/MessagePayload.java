package sh.pustka.quench.impl.net;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** A mod's message as Minecraft carries it: a custom payload with the type's id, and the bytes its writer wrote. */
record MessagePayload(MessageTypeImpl<?> messageType, byte[] bytes) implements CustomPacketPayload {
    @Override
    public Type<MessagePayload> type() {
        return messageType.payloadType();
    }
}
