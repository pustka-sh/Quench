package sh.pustka.quench.api.net;

import java.util.UUID;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.world.QPos;

/**
 * Where a message's {@link MessageType.Reader} reads its values back, in the order they were
 * written. Reading past the end throws, and the message is dropped.
 */
public interface MessageInput {
    boolean readBoolean();

    /** A byte, from -128 to 127. */
    byte readByte();

    int readInt();

    int readVarInt();

    long readLong();

    float readFloat();

    double readDouble();

    String readString();

    QId readId();

    QPos readPos();

    UUID readUuid();

    byte[] readBytes();

    /**
     * How many bytes are left: more than 0 after the last value a writer always writes means a
     * newer version of the mod sent it, with values added at the end.
     */
    int remaining();
}
