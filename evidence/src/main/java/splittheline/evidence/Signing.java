package splittheline.evidence;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.Signature;
import splittheline.evidence.EvidenceException.Problem;

/** SHA-256 with ECDSA by the platform, with the keys that are named in the manifest. */
final class Signing {
    static final int MAX_SIGNATURE_SIZE = 72;

    private Signing() {}

    static void verify(PublicKey key, byte[] message, byte[] signature) throws EvidenceException {
        boolean valid;
        try {
            Signature verifier = Signature.getInstance("SHA256withECDSA");
            verifier.initVerify(key);
            verifier.update(message);
            valid = verifier.verify(signature);
        } catch (GeneralSecurityException e) {
            throw new EvidenceException(Problem.BAD_SIGNATURE, "the signature is unusable", e);
        }
        if (!valid) {
            throw new EvidenceException(Problem.BAD_SIGNATURE, "it was not signed with this key");
        }
    }

    static byte[] sha256(byte[] content) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(content);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
