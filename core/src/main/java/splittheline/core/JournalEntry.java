package splittheline.core;

import java.nio.ByteBuffer;

/**
 * One committed operation in a device's journal. Its digest covers the event, the device, the
 * previous digest and everything below, so entries cannot be changed or reordered unnoticed. The
 * chain cannot show that the latest entries are missing. Only a {@link FinalHead} can.
 *
 * <pre>
 * size digest input
 *   32 manifest digest
 *    2 device
 *    8 sequence, from 1
 *   32 previous entry's digest, zero for the first
 *    1 kind
 *   32 operation ID
 *    4 body size
 *      body
 * </pre>
 *
 * @param operationId identity of the ticket, request or grant concerned, or of the manifest
 */
public record JournalEntry(
        long sequence, Bytes previousDigest, Kind kind, Bytes operationId, Bytes body, Bytes digest) {

    /** What was committed. The comment gives the body. */
    public enum Kind {
        /** Empty. */
        ENROLLED(1),
        /** The signed start record. */
        OPENED(2),
        /** The ticket number, 4 bytes. */
        ADMITTED(3),
        /** The signed request. */
        REQUESTED(4),
        /** The signed chain, with the new grant last. */
        EXPORTED(5),
        /** The signed chain that was accepted. */
        IMPORTED(6),
        /** The signed receipt. */
        ACKNOWLEDGED(7),
        /** A valid signed chain that contradicts the one accepted before. */
        CONFLICT(8),
        /** Empty. Always the last entry. */
        CLOSED(9);

        private final int code;

        Kind(int code) {
            this.code = code;
        }

        public int code() {
            return code;
        }

        public static Kind of(int code) {
            for (Kind kind : values()) {
                if (kind.code == code) {
                    return kind;
                }
            }
            throw new IllegalArgumentException("no such journal kind: " + code);
        }
    }

    private static final Bytes NO_PREVIOUS = Bytes.of(new byte[Wire.DIGEST_SIZE]);

    /** The entry after {@code last}, or the first one when that is null. */
    public static JournalEntry after(
            JournalEntry last, EventManifest manifest, int device, Kind kind, byte[] operationId,
            byte[] body) {
        long sequence = last == null ? 1 : last.sequence + 1;
        Bytes previous = last == null ? NO_PREVIOUS : last.digest;
        return new JournalEntry(sequence, previous, kind, Bytes.of(operationId), Bytes.of(body),
                digest(manifest, device, sequence, previous, kind, operationId, body));
    }

    /** Whether this entry is intact and directly follows {@code last}, or starts the journal. */
    public boolean follows(JournalEntry last, EventManifest manifest, int device) {
        return operationId.size() == Wire.DIGEST_SIZE && equals(after(
                last, manifest, device, kind, operationId.toByteArray(), body.toByteArray()));
    }

    private static Bytes digest(
            EventManifest manifest, int device, long sequence, Bytes previous, Kind kind,
            byte[] operationId, byte[] body) {
        if (operationId.length != Wire.DIGEST_SIZE) {
            throw new IllegalArgumentException("an operation ID has 32 bytes");
        }
        return Bytes.of(Wire.sha256(ByteBuffer.allocate(32 + 2 + 8 + 32 + 1 + 32 + 4 + body.length)
                .put(manifest.digest())
                .putShort((short) device)
                .putLong(sequence)
                .put(previous.toByteArray())
                .put((byte) kind.code)
                .put(operationId)
                .putInt(body.length)
                .put(body)
                .array()));
    }
}
