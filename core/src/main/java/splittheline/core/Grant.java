package splittheline.core;

import java.nio.ByteBuffer;
import java.util.Arrays;
import splittheline.core.ProtocolException.Reason;

/**
 * The unsigned grant record, held as its exact 107 encoded bytes.
 *
 * <pre>
 * offset size field
 *      0    1 version, {@link WireProtocol#VERSION}
 *      1    1 type, {@link WireProtocol#TRANSFER_GRANT}
 *      2   32 manifest digest
 *     34    4 group
 *     38    1 hop, 1 or 2
 *     39    2 source device
 *     41    2 destination device
 *     43   16 request nonce
 *     59   32 parent grant ID, zero at the first hop
 *     91   16 used bitmap, bit 0 is the least significant bit of byte 0
 * </pre>
 *
 * Integers are unsigned and big-endian.
 */
public final class Grant {
    public static final int SIZE = 107;
    public static final int VERSION = WireProtocol.VERSION;
    public static final int TYPE = WireProtocol.TRANSFER_GRANT;
    public static final int MAX_HOPS = 2;
    public static final int DIGEST_SIZE = 32;
    public static final int NONCE_SIZE = 16;
    public static final int BITMAP_SIZE = 16;

    private static final int MANIFEST_AT = 2;
    private static final int GROUP_AT = 34;
    private static final int HOP_AT = 38;
    private static final int SOURCE_AT = 39;
    private static final int DESTINATION_AT = 41;
    private static final int NONCE_AT = 43;
    private static final int PARENT_AT = 59;
    private static final int BITMAP_AT = 91;
    /** A group has 125 tickets, so bits 125 to 127 are always zero. */
    private static final int PADDING_MASK = 0xE0;

    private final byte[] bytes;

    private Grant(byte[] bytes) {
        this.bytes = bytes;
    }

    public static Grant create(
            byte[] manifestDigest,
            long group,
            int hop,
            int source,
            int destination,
            byte[] nonce,
            byte[] parentId,
            byte[] bitmap)
            throws ProtocolException {
        Wire.requireSize(manifestDigest, DIGEST_SIZE);
        Wire.requireSize(nonce, NONCE_SIZE);
        Wire.requireSize(parentId, DIGEST_SIZE);
        Wire.requireSize(bitmap, BITMAP_SIZE);
        Wire.requireUnsigned(group, 32);
        Wire.requireUnsigned(hop, 8);
        Wire.requireUnsigned(source, 16);
        Wire.requireUnsigned(destination, 16);
        return decode(Wire.newRecord(SIZE, TYPE)
                .put(manifestDigest)
                .putInt((int) group)
                .put((byte) hop)
                .putShort((short) source)
                .putShort((short) destination)
                .put(nonce)
                .put(parentId)
                .put(bitmap)
                .array());
    }

    public static Grant decode(byte[] encoded) throws ProtocolException {
        Wire.requireSize(encoded, SIZE);
        Wire.requireHeader(encoded, TYPE);
        Grant grant = new Grant(encoded.clone());
        if (grant.hop() < 1 || grant.hop() > MAX_HOPS) {
            throw new ProtocolException(Reason.BAD_HOP);
        }
        if (grant.source() == grant.destination()) {
            throw new ProtocolException(Reason.REPEATED_HOLDER);
        }
        if ((grant.bytes[SIZE - 1] & PADDING_MASK) != 0) {
            throw new ProtocolException(Reason.BAD_PADDING);
        }
        return grant;
    }

    public byte[] encoded() {
        return bytes.clone();
    }

    /** SHA-256 of the unsigned record. A second signature over the same grant keeps the same ID. */
    public byte[] id() {
        return Wire.sha256(bytes);
    }

    public byte[] manifestDigest() {
        return slice(MANIFEST_AT, DIGEST_SIZE);
    }

    public long group() {
        return Integer.toUnsignedLong(ByteBuffer.wrap(bytes).getInt(GROUP_AT));
    }

    public int hop() {
        return Byte.toUnsignedInt(bytes[HOP_AT]);
    }

    public int source() {
        return Short.toUnsignedInt(ByteBuffer.wrap(bytes).getShort(SOURCE_AT));
    }

    public int destination() {
        return Short.toUnsignedInt(ByteBuffer.wrap(bytes).getShort(DESTINATION_AT));
    }

    public byte[] nonce() {
        return slice(NONCE_AT, NONCE_SIZE);
    }

    public byte[] parentId() {
        return slice(PARENT_AT, DIGEST_SIZE);
    }

    public byte[] bitmap() {
        return slice(BITMAP_AT, BITMAP_SIZE);
    }

    private byte[] slice(int from, int size) {
        return Arrays.copyOfRange(bytes, from, from + size);
    }
}
