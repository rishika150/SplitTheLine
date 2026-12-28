package splittheline.core;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import splittheline.core.ProtocolException.Reason;

/** What all binary records share. Integers are unsigned and big-endian. */
final class Wire {
    static final int DIGEST_SIZE = 32;
    static final int HEADER_SIZE = 2;

    private Wire() {}

    static ByteBuffer newRecord(int size, int type) {
        return ByteBuffer.allocate(size).put((byte) WireProtocol.VERSION).put((byte) type);
    }

    static void requireHeader(byte[] record, int type) throws ProtocolException {
        require(record.length >= HEADER_SIZE, Reason.BAD_LENGTH);
        require(record[0] == WireProtocol.VERSION, Reason.BAD_VERSION);
        require(record[1] == type, Reason.BAD_TYPE);
    }

    static void requireSize(byte[] field, int size) throws ProtocolException {
        require(field.length == size, Reason.BAD_LENGTH);
    }

    static void requireUnsigned(long value, int bits) {
        if (value < 0 || value >>> bits != 0) {
            throw new IllegalArgumentException("not an unsigned " + bits + "-bit value: " + value);
        }
    }

    static byte[] take(ByteBuffer in, int size) throws ProtocolException {
        require(in.remaining() >= size, Reason.BAD_LENGTH);
        byte[] out = new byte[size];
        in.get(out);
        return out;
    }

    static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static void require(boolean condition, Reason reason) throws ProtocolException {
        if (!condition) {
            throw new ProtocolException(reason);
        }
    }
}
