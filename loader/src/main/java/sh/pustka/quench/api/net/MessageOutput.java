package sh.pustka.quench.api.net;

import java.util.UUID;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.world.QPos;

/** Where a message's {@link MessageType.Writer} writes its values, one after another. */
public interface MessageOutput {
    MessageOutput writeBoolean(boolean value);

    /** The value's lowest 8 bits. */
    MessageOutput writeByte(int value);

    MessageOutput writeInt(int value);

    /** An int in 1 to 5 bytes: fewer for small values, and 5 for any negative one. */
    MessageOutput writeVarInt(int value);

    MessageOutput writeLong(long value);

    MessageOutput writeFloat(float value);

    MessageOutput writeDouble(double value);

    /**
     * Text of up to 32,767 characters.
     *
     * @throws IllegalArgumentException if it's longer
     */
    MessageOutput writeString(String value);

    MessageOutput writeId(QId value);

    MessageOutput writePos(QPos value);

    MessageOutput writeUuid(UUID value);

    /** The bytes, after how many there are. */
    MessageOutput writeBytes(byte[] value);
}
