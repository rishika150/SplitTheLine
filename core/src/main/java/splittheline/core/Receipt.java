package splittheline.core;

import java.security.GeneralSecurityException;
import java.util.Arrays;
import splittheline.core.ProtocolException.Reason;

/**
 * A recipient's signed statement that it has stored a grant. It informs the sender and never
 * changes who holds the group.
 *
 * <pre>
 * offset size field
 *      0    1 version
 *      1    1 type, {@link WireProtocol#ACKNOWLEDGEMENT_RECEIPT}
 *      2   32 manifest digest
 *     34   32 grant ID
 *     66    2 recipient device, which signs
 *     68    4 group
 * </pre>
 */
public final class Receipt {
    public static final int SIZE = 72;

    private static final int MANIFEST_AT = 2;
    private static final int GRANT_AT = 34;
    private static final int RECIPIENT_AT = 66;
    private static final int GROUP_AT = 68;

    private final SignedRecord signed;

    private Receipt(SignedRecord signed) {
        this.signed = signed;
    }

    public static Receipt create(Grant grant, RecordSigner recipient)
            throws GeneralSecurityException, ProtocolException {
        return new Receipt(SignedRecord.sign(
                Wire.newRecord(SIZE, WireProtocol.ACKNOWLEDGEMENT_RECEIPT)
                        .put(grant.manifestDigest())
                        .put(grant.id())
                        .putShort((short) grant.destination())
                        .putInt((int) grant.group())
                        .array(),
                recipient));
    }

    /** Checks structure only. A decoded receipt is untrusted until {@link #verify} succeeds. */
    public static Receipt decode(byte[] envelope) throws ProtocolException {
        return new Receipt(
                SignedRecord.decode(envelope, SIZE, WireProtocol.ACKNOWLEDGEMENT_RECEIPT));
    }

    public void verify(EventManifest manifest) throws ProtocolException {
        Wire.require(Arrays.equals(manifestDigest(), manifest.digest()), Reason.WRONG_MANIFEST);
        Wire.require(manifest.hasGroup(group()), Reason.WRONG_GROUP);
        Wire.require(manifest.keyOf(recipient()) != null, Reason.UNKNOWN_DEVICE);
        signed.verify(manifest.keyOf(recipient()));
    }

    /** Whether this is the named recipient's receipt for exactly this grant. */
    public boolean isFor(Grant grant) {
        return Arrays.equals(grantId(), grant.id())
                && recipient() == grant.destination()
                && group() == grant.group();
    }

    public byte[] manifestDigest() {
        return signed.bytes(MANIFEST_AT, Wire.DIGEST_SIZE);
    }

    public byte[] grantId() {
        return signed.bytes(GRANT_AT, Wire.DIGEST_SIZE);
    }

    public int recipient() {
        return Short.toUnsignedInt(signed.fields().getShort(RECIPIENT_AT));
    }

    public long group() {
        return Integer.toUnsignedLong(signed.fields().getInt(GROUP_AT));
    }

    public byte[] encoded() {
        return signed.encoded();
    }
}
