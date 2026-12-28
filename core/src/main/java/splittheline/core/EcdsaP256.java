package splittheline.core;

import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.SignatureException;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import splittheline.core.ProtocolException.Reason;

/** SHA-256 with ECDSA over secp256r1, performed by the platform's own provider. */
final class EcdsaP256 {
    static final int MAX_SIGNATURE_SIZE = 72;
    private static final String ALGORITHM = "SHA256withECDSA";
    private static final int MAX_INTEGER_SIZE = 33;

    private EcdsaP256() {}

    static byte[] sign(PrivateKey key, byte[] message) throws GeneralSecurityException {
        Signature signer = Signature.getInstance(ALGORITHM);
        signer.initSign(key);
        signer.update(message);
        return signer.sign();
    }

    static void verify(PublicKey key, byte[] message, byte[] signature) throws ProtocolException {
        try {
            if (!isP256(key)) {
                throw new ProtocolException(Reason.UNSUITABLE_KEY);
            }
            Signature verifier = Signature.getInstance(ALGORITHM);
            verifier.initVerify(key);
            verifier.update(message);
            if (!verifier.verify(signature)) {
                throw new ProtocolException(Reason.BAD_SIGNATURE);
            }
        } catch (SignatureException e) {
            throw new ProtocolException(Reason.BAD_SIGNATURE);
        } catch (GeneralSecurityException e) {
            throw new ProtocolException(Reason.UNSUITABLE_KEY);
        }
    }

    /**
     * Accepts only the one DER form of a signature, so that providers which differ in how leniently
     * they parse cannot disagree about a message. The values themselves are left to the provider.
     */
    static void requireCanonicalDer(byte[] der) throws ProtocolException {
        if (der.length < 8
                || der.length > MAX_SIGNATURE_SIZE
                || der[0] != 0x30
                || der[1] != der.length - 2) {
            throw new ProtocolException(Reason.BAD_SIGNATURE_ENCODING);
        }
        int end = positiveIntegerEnd(der, positiveIntegerEnd(der, 2));
        if (end != der.length) {
            throw new ProtocolException(Reason.BAD_SIGNATURE_ENCODING);
        }
    }

    private static int positiveIntegerEnd(byte[] der, int at) throws ProtocolException {
        if (at + 2 < der.length && der[at] == 0x02) {
            int size = der[at + 1];
            int first = at + 2;
            boolean fits = size >= 1 && size <= MAX_INTEGER_SIZE && first + size <= der.length;
            if (fits
                    && der[first] >= 0
                    && !(der[first] == 0 && (size == 1 || der[first + 1] >= 0))) {
                return first + size;
            }
        }
        throw new ProtocolException(Reason.BAD_SIGNATURE_ENCODING);
    }

    private static boolean isP256(PublicKey key) throws GeneralSecurityException {
        if (!(key instanceof ECPublicKey)) {
            return false;
        }
        AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
        parameters.init(new ECGenParameterSpec("secp256r1"));
        ECParameterSpec expected = parameters.getParameterSpec(ECParameterSpec.class);
        ECParameterSpec actual = ((ECPublicKey) key).getParams();
        return actual != null
                && expected.getCurve().equals(actual.getCurve())
                && expected.getGenerator().equals(actual.getGenerator())
                && expected.getOrder().equals(actual.getOrder())
                && expected.getCofactor() == actual.getCofactor();
    }
}
