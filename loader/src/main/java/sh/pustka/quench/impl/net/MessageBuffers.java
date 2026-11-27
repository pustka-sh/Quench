package sh.pustka.quench.impl.net;

import java.util.UUID;

import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.Identifier;

import sh.pustka.quench.api.QId;
import sh.pustka.quench.api.net.MessageInput;
import sh.pustka.quench.api.net.MessageOutput;
import sh.pustka.quench.api.world.QPos;

/** A message's values as Minecraft writes its own packets' values, so they're laid out the same way. */
final class MessageBuffers {
    /** As Minecraft's strings in packets. */
    private static final int MAX_STRING = 32_767;

    private MessageBuffers() {
    }

    static final class Output implements MessageOutput {
        private final FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());

        byte[] toBytes() {
            byte[] bytes = new byte[buf.readableBytes()];
            buf.getBytes(buf.readerIndex(), bytes);
            return bytes;
        }

        @Override
        public MessageOutput writeBoolean(boolean value) {
            buf.writeBoolean(value);
            return this;
        }

        @Override
        public MessageOutput writeByte(int value) {
            buf.writeByte(value);
            return this;
        }

        @Override
        public MessageOutput writeInt(int value) {
            buf.writeInt(value);
            return this;
        }

        @Override
        public MessageOutput writeVarInt(int value) {
            buf.writeVarInt(value);
            return this;
        }

        @Override
        public MessageOutput writeLong(long value) {
            buf.writeLong(value);
            return this;
        }

        @Override
        public MessageOutput writeFloat(float value) {
            buf.writeFloat(value);
            return this;
        }

        @Override
        public MessageOutput writeDouble(double value) {
            buf.writeDouble(value);
            return this;
        }

        @Override
        public MessageOutput writeString(String value) {
            if (value.length() > MAX_STRING) {
                throw new IllegalArgumentException("Text in a message can be up to 32,767 characters, and this has " + value.length());
            }
            buf.writeUtf(value, MAX_STRING);
            return this;
        }

        @Override
        public MessageOutput writeId(QId value) {
            buf.writeIdentifier((Identifier) (Object) value);
            return this;
        }

        @Override
        public MessageOutput writePos(QPos value) {
            buf.writeBlockPos((BlockPos) (Object) value);
            return this;
        }

        @Override
        public MessageOutput writeUuid(UUID value) {
            buf.writeUUID(value);
            return this;
        }

        @Override
        public MessageOutput writeBytes(byte[] value) {
            buf.writeByteArray(value);
            return this;
        }
    }

    static final class Input implements MessageInput {
        private final FriendlyByteBuf buf;

        Input(byte[] bytes) {
            buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes));
        }

        @Override
        public boolean readBoolean() {
            return buf.readBoolean();
        }

        @Override
        public byte readByte() {
            return buf.readByte();
        }

        @Override
        public int readInt() {
            return buf.readInt();
        }

        @Override
        public int readVarInt() {
            return buf.readVarInt();
        }

        @Override
        public long readLong() {
            return buf.readLong();
        }

        @Override
        public float readFloat() {
            return buf.readFloat();
        }

        @Override
        public double readDouble() {
            return buf.readDouble();
        }

        @Override
        public String readString() {
            return buf.readUtf(MAX_STRING);
        }

        @Override
        public QId readId() {
            return (QId) (Object) buf.readIdentifier();
        }

        @Override
        public QPos readPos() {
            return (QPos) (Object) buf.readBlockPos();
        }

        @Override
        public UUID readUuid() {
            return buf.readUUID();
        }

        @Override
        public byte[] readBytes() {
            // Never more than are left, so a bad count can't make it allocate more than the message holds
            return buf.readByteArray(buf.readableBytes());
        }

        @Override
        public int remaining() {
            return buf.readableBytes();
        }
    }
}
