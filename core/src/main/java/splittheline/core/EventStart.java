package splittheline.core;

import java.security.GeneralSecurityException;
import java.util.Arrays;
import splittheline.core.ProtocolException.Reason;

/**
 * The issuer's signed instruction that an enrolled device may begin. The record is the version, the
 * type {@link WireProtocol#EVENT_START} and the 32-byte manifest digest.
 */
public final class EventStart {
    public static final int SIZE = 34;

    private static final int MANIFEST_AT = 2;

    private final SignedRecord signed;

    private EventStart(SignedRecord signed) {
        this.signed = signed;
    }

    public static EventStart create(EventManifest manifest, RecordSigner issuer)
            throws GeneralSecurityException, ProtocolException {
        return new EventStart(SignedRecord.sign(
                Wire.newRecord(SIZE, WireProtocol.EVENT_START).put(manifest.digest()).array(),
                issuer));
    }

    public static EventStart decode(byte[] envelope) throws ProtocolException {
        return new EventStart(SignedRecord.decode(envelope, SIZE, WireProtocol.EVENT_START));
    }

    public void verify(EventManifest manifest) throws ProtocolException {
        Wire.require(Arrays.equals(signed.bytes(MANIFEST_AT, Wire.DIGEST_SIZE), manifest.digest()),
                Reason.WRONG_MANIFEST);
        signed.verify(manifest.issuerKey());
    }

    public byte[] encoded() {
        return signed.encoded();
    }
}
