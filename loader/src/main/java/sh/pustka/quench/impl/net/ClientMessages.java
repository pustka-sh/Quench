package sh.pustka.quench.impl.net;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;

/** The client's half: sending to the server it plays on. A dedicated server never loads it. */
final class ClientMessages {
    private ClientMessages() {
    }

    /** Sends the message, or drops it outside a world, with no connection to send it on. */
    static void send(MessagePayload payload) {
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        if (connection != null) {
            connection.send(new ServerboundCustomPayloadPacket(payload));
        }
    }
}
