package splittheline.core;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.PublicKey;
import java.util.Arrays;
import splittheline.core.ProtocolException.Reason;

/** A manifest with the event issuer's signature. */
public final class SignedManifest {
    private final EventManifest manifest;
    private final SignedRecord signed;

    private SignedManifest(EventManifest manifest, SignedRecord signed) {
        this.manifest = manifest;
        this.signed = signed;
    }

    public static SignedManifest sign(EventManifest manifest, RecordSigner issuer)
            throws GeneralSecurityException, ProtocolException {
        return new SignedManifest(manifest, SignedRecord.sign(manifest.encoded(), issuer));
    }

    public static SignedManifest decode(byte[] envelope) throws ProtocolException {
        ByteBuffer in = ByteBuffer.wrap(envelope);
        EventManifest manifest = EventManifest.read(in);
        return new SignedManifest(manifest,
                SignedRecord.decode(envelope, in.position(), WireProtocol.EVENT_MANIFEST));
    }

    /** The manifest names its issuer's key, but only the caller can say that the key is trusted. */
    public void verify(PublicKey trustedIssuer) throws ProtocolException {
        Wire.require(Arrays.equals(EcdsaP256.encodePublicKey(trustedIssuer),
                EcdsaP256.encodePublicKey(manifest.issuerKey())), Reason.BAD_KEY);
        signed.verify(trustedIssuer);
    }

    public EventManifest manifest() {
        return manifest;
    }

    public byte[] encoded() {
        return signed.encoded();
    }
}
