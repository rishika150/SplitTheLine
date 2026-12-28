package splittheline.core;

import java.security.GeneralSecurityException;
import java.security.PrivateKey;

/** A grant with the signature over its complete unsigned record. */
public final class SignedGrant {
    private final Grant grant;
    private final byte[] signature;

    SignedGrant(Grant grant, byte[] signature) throws ProtocolException {
        EcdsaP256.requireCanonicalDer(signature);
        this.grant = grant;
        this.signature = signature.clone();
    }

    public static SignedGrant sign(Grant grant, PrivateKey sourceKey)
            throws GeneralSecurityException, ProtocolException {
        return sign(grant, RecordSigner.with(sourceKey));
    }

    public static SignedGrant sign(Grant grant, RecordSigner source)
            throws GeneralSecurityException, ProtocolException {
        return new SignedGrant(grant, source.sign(grant.encoded()));
    }

    public Grant grant() {
        return grant;
    }

    public byte[] signature() {
        return signature.clone();
    }
}
