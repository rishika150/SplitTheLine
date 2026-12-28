package splittheline.core;

import java.security.GeneralSecurityException;
import java.util.Arrays;
import splittheline.core.ProtocolException.Reason;

/**
 * A spare's signed request to receive one group from one device.
 *
 * <pre>
 * offset size field
 *      0    1 version
 *      1    1 type, {@link WireProtocol#TRANSFER_REQUEST}
 *      2   32 manifest digest
 *     34    4 group
 *     38    2 source device
 *     40    2 recipient device, which signs
 *     42   16 nonce
 * </pre>
 */
public final class TransferRequest {
    public static final int SIZE = 58;

    private static final int MANIFEST_AT = 2;
    private static final int GROUP_AT = 34;
    private static final int SOURCE_AT = 38;
    private static final int RECIPIENT_AT = 40;
    private static final int NONCE_AT = 42;

    private final SignedRecord signed;

    private TransferRequest(SignedRecord signed) throws ProtocolException {
        this.signed = signed;
        Wire.require(source() != recipient(), Reason.REPEATED_HOLDER);
    }

    public static TransferRequest create(
            EventManifest manifest,
            long group,
            int source,
            int recipient,
            byte[] nonce,
            RecordSigner recipientSigner)
            throws GeneralSecurityException, ProtocolException {
        Wire.requireUnsigned(group, 32);
        Wire.requireUnsigned(source, 16);
        Wire.requireUnsigned(recipient, 16);
        Wire.requireSize(nonce, Grant.NONCE_SIZE);
        return new TransferRequest(SignedRecord.sign(
                Wire.newRecord(SIZE, WireProtocol.TRANSFER_REQUEST)
                        .put(manifest.digest())
                        .putInt((int) group)
                        .putShort((short) source)
                        .putShort((short) recipient)
                        .put(nonce)
                        .array(),
                recipientSigner));
    }

    /** Checks structure only. A decoded request is untrusted until {@link #verify} succeeds. */
    public static TransferRequest decode(byte[] envelope) throws ProtocolException {
        return new TransferRequest(
                SignedRecord.decode(envelope, SIZE, WireProtocol.TRANSFER_REQUEST));
    }

    /** Checks that an eligible spare signed this, and that it asks a device that could agree. */
    public void verify(EventManifest manifest) throws ProtocolException {
        Wire.require(Arrays.equals(manifestDigest(), manifest.digest()), Reason.WRONG_MANIFEST);
        Wire.require(manifest.hasGroup(group()), Reason.WRONG_GROUP);
        Wire.require(manifest.keyOf(recipient()) != null, Reason.UNKNOWN_DEVICE);
        Wire.require(manifest.isSpare(recipient()), Reason.INELIGIBLE_DEVICE);
        Wire.require(manifest.mayHold(source(), group()), Reason.WRONG_SOURCE);
        signed.verify(manifest.keyOf(recipient()));
    }

    public byte[] manifestDigest() {
        return signed.bytes(MANIFEST_AT, Wire.DIGEST_SIZE);
    }

    public long group() {
        return Integer.toUnsignedLong(signed.fields().getInt(GROUP_AT));
    }

    public int source() {
        return Short.toUnsignedInt(signed.fields().getShort(SOURCE_AT));
    }

    public int recipient() {
        return Short.toUnsignedInt(signed.fields().getShort(RECIPIENT_AT));
    }

    public byte[] nonce() {
        return signed.bytes(NONCE_AT, Grant.NONCE_SIZE);
    }

    public byte[] id() {
        return signed.id();
    }

    public byte[] encoded() {
        return signed.encoded();
    }
}
