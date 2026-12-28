package splittheline.core;

import java.util.Arrays;

/** An immutable byte string, compared by content. */
public final class Bytes {
    private static final int LONGEST_PRINTED = 32;
    private static final String HEX = "0123456789abcdef";

    private final byte[] value;

    private Bytes(byte[] value) {
        this.value = value;
    }

    public static Bytes of(byte[] value) {
        return new Bytes(value.clone());
    }

    public int size() {
        return value.length;
    }

    public byte[] toByteArray() {
        return value.clone();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Bytes && Arrays.equals(value, ((Bytes) other).value);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(value);
    }

    /** Prints digests in full. Anything longer may be a usable ticket, which must not reach a log. */
    @Override
    public String toString() {
        if (value.length > LONGEST_PRINTED) {
            return "[" + value.length + " bytes]";
        }
        StringBuilder hex = new StringBuilder(2 * value.length);
        for (byte b : value) {
            hex.append(HEX.charAt((b >> 4) & 0xF)).append(HEX.charAt(b & 0xF));
        }
        return hex.toString();
    }
}
