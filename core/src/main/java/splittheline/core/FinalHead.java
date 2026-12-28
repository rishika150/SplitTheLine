package splittheline.core;

import java.security.GeneralSecurityException;
import java.util.Arrays;
import splittheline.core.ProtocolException.Reason;

/**
 * A device's signed statement of where its journal ends. Without one, a journal that has lost its
 * latest entries looks the same as a complete one.
 *
 * <pre>
 * offset size field
 *      0    1 version
 *      1    1 type, {@link WireProtocol#FINAL_HEAD}
 *      2   32 manifest digest
 *     34    2 device, which signs
 *     36    8 sequence of the last journal entry
 *     44   32 digest of the last journal entry
 * </pre>
 */
public final class FinalHead {
    public static final int SIZE = 76;

    private static final int MANIFEST_AT = 2;
    private static final int DEVICE_AT = 34;
    private static final int SEQUENCE_AT = 36;
    private static final int DIGEST_AT = 44;

    private final SignedRecord signed;

    private FinalHead(SignedRecord signed) {
        this.signed = signed;
    }

    public static FinalHead create(
            EventManifest manifest, int device, JournalEntry last, RecordSigner signer)
            throws GeneralSecurityException, ProtocolException {
        Wire.requireUnsigned(device, 16);
        return new FinalHead(SignedRecord.sign(
                Wire.newRecord(SIZE, WireProtocol.FINAL_HEAD)
                        .put(manifest.digest())
                        .putShort((short) device)
                        .putLong(last.sequence())
                        .put(last.digest().toByteArray())
                        .array(),
                signer));
    }

    public static FinalHead decode(byte[] envelope) throws ProtocolException {
        return new FinalHead(SignedRecord.decode(envelope, SIZE, WireProtocol.FINAL_HEAD));
    }

    public void verify(EventManifest manifest) throws ProtocolException {
        Wire.require(Arrays.equals(signed.bytes(MANIFEST_AT, Wire.DIGEST_SIZE), manifest.digest()),
                Reason.WRONG_MANIFEST);
        Wire.require(manifest.keyOf(device()) != null, Reason.UNKNOWN_DEVICE);
        signed.verify(manifest.keyOf(device()));
    }

    public int device() {
        return Short.toUnsignedInt(signed.fields().getShort(DEVICE_AT));
    }

    public long sequence() {
        return signed.fields().getLong(SEQUENCE_AT);
    }

    public Bytes digest() {
        return Bytes.of(signed.bytes(DIGEST_AT, Wire.DIGEST_SIZE));
    }

    public byte[] encoded() {
        return signed.encoded();
    }
}
