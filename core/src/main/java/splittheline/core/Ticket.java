package splittheline.core;

import java.security.GeneralSecurityException;
import java.util.Arrays;
import splittheline.core.ProtocolException.Reason;

/**
 * A signed ticket. Whoever carries it may enter once. It does not say who holds its group.
 *
 * <pre>
 * offset size field
 *      0    1 version
 *      1    1 type, {@link WireProtocol#TICKET}
 *      2   32 manifest digest
 *     34    4 ticket number, from 1
 * </pre>
 */
public final class Ticket {
    public static final int SIZE = 38;

    private static final int MANIFEST_AT = 2;
    private static final int NUMBER_AT = 34;

    private final SignedRecord signed;

    private Ticket(SignedRecord signed) {
        this.signed = signed;
    }

    public static Ticket issue(EventManifest manifest, long number, RecordSigner issuer)
            throws GeneralSecurityException, ProtocolException {
        return new Ticket(SignedRecord.sign(record(manifest, number), issuer));
    }

    /** Checks structure only. A decoded ticket is untrusted until {@link #verify} succeeds. */
    public static Ticket decode(byte[] envelope) throws ProtocolException {
        return new Ticket(SignedRecord.decode(envelope, SIZE, WireProtocol.TICKET));
    }

    public void verify(EventManifest manifest) throws ProtocolException {
        Wire.require(Arrays.equals(manifestDigest(), manifest.digest()), Reason.WRONG_MANIFEST);
        signed.verify(manifest.issuerKey());
        Wire.require(manifest.hasTicket(number()), Reason.BAD_TICKET_NUMBER);
    }

    public byte[] manifestDigest() {
        return signed.bytes(MANIFEST_AT, Wire.DIGEST_SIZE);
    }

    public long number() {
        return Integer.toUnsignedLong(signed.fields().getInt(NUMBER_AT));
    }

    public byte[] encoded() {
        return signed.encoded();
    }

    /** The identity of a ticket follows from its number, whatever its signature. */
    public static byte[] idOf(EventManifest manifest, long number) {
        return Wire.sha256(record(manifest, number));
    }

    private static byte[] record(EventManifest manifest, long number) {
        if (!manifest.hasTicket(number)) {
            throw new IllegalArgumentException("no such ticket: " + number);
        }
        return Wire.newRecord(SIZE, WireProtocol.TICKET)
                .put(manifest.digest()).putInt((int) number).array();
    }
}
