package splittheline.core;

import java.util.Arrays;
import splittheline.core.ProtocolException.Reason;

/**
 * Which tickets of a group have been admitted. Bit 0 is the least significant bit of byte 0. The
 * only change on offer is setting a bit.
 */
public final class UsedBitmap {
    public static final int SIZE = Grant.BITMAP_SIZE;

    private final byte[] bits;

    private UsedBitmap(byte[] bits) {
        this.bits = bits;
    }

    public static UsedBitmap empty() {
        return new UsedBitmap(new byte[SIZE]);
    }

    public static UsedBitmap of(byte[] encoded) throws ProtocolException {
        Wire.requireSize(encoded, SIZE);
        UsedBitmap bitmap = new UsedBitmap(encoded.clone());
        Wire.require(bitmap.fits(TicketGroup.MAX_SIZE), Reason.BAD_PADDING);
        return bitmap;
    }

    public boolean isUsed(int position) {
        requirePosition(position);
        return (bits[position / 8] & mask(position)) != 0;
    }

    /** Returns a copy with one more bit set. */
    public UsedBitmap with(int position) {
        if (isUsed(position)) {
            throw new IllegalArgumentException("already used: " + position);
        }
        byte[] next = bits.clone();
        next[position / 8] |= (byte) mask(position);
        return new UsedBitmap(next);
    }

    /** Whether every used bit belongs to a group of this size. */
    public boolean fits(int groupSize) {
        for (int position = groupSize; position < 8 * SIZE; position++) {
            if ((bits[position / 8] & mask(position)) != 0) {
                return false;
            }
        }
        return true;
    }

    public int count() {
        int count = 0;
        for (byte b : bits) {
            count += Integer.bitCount(Byte.toUnsignedInt(b));
        }
        return count;
    }

    public byte[] toByteArray() {
        return bits.clone();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof UsedBitmap && Arrays.equals(bits, ((UsedBitmap) other).bits);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(bits);
    }

    @Override
    public String toString() {
        return Bytes.of(bits).toString();
    }

    private static int mask(int position) {
        return 1 << (position % 8);
    }

    private static void requirePosition(int position) {
        if (position < 0 || position >= TicketGroup.MAX_SIZE) {
            throw new IllegalArgumentException("not a position in a group: " + position);
        }
    }
}
