package splittheline.core;

import java.security.GeneralSecurityException;
import java.security.PrivateKey;

/** Signs with one private key, which may stay inside secure hardware. */
@FunctionalInterface
public interface RecordSigner {
    /** Returns the DER encoded ECDSA signature over the SHA-256 digest of the record. */
    byte[] sign(byte[] record) throws GeneralSecurityException;

    static RecordSigner with(PrivateKey key) {
        return record -> EcdsaP256.sign(key, record);
    }
}
