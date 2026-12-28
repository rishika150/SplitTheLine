package splittheline.core;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.SignatureException;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECFieldFp;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.EllipticCurve;
import splittheline.core.ProtocolException.Reason;

/** SHA-256 with ECDSA over secp256r1, performed by the platform's own provider. */
final class EcdsaP256 {
    static final int MAX_SIGNATURE_SIZE = 72;
    /** 0x04, then both coordinates of the point. */
    static final int PUBLIC_KEY_SIZE = 65;
    private static final int COORDINATE_SIZE = 32;
    private static final byte UNCOMPRESSED = 0x04;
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

    static byte[] encodePublicKey(PublicKey key) throws ProtocolException {
        try {
            Wire.require(isP256(key), Reason.BAD_KEY);
        } catch (GeneralSecurityException e) {
            throw new ProtocolException(Reason.BAD_KEY);
        }
        ECPoint point = ((ECPublicKey) key).getW();
        requireOnCurve(point, ((ECPublicKey) key).getParams().getCurve());
        ByteBuffer out = ByteBuffer.allocate(PUBLIC_KEY_SIZE).put(UNCOMPRESSED);
        putCoordinate(out, point.getAffineX());
        putCoordinate(out, point.getAffineY());
        return out.array();
    }

    static PublicKey decodePublicKey(byte[] encoded) throws ProtocolException {
        Wire.require(encoded.length == PUBLIC_KEY_SIZE && encoded[0] == UNCOMPRESSED,
                Reason.BAD_KEY);
        ByteBuffer in = ByteBuffer.wrap(encoded, 1, PUBLIC_KEY_SIZE - 1);
        ECPoint point = new ECPoint(
                new BigInteger(1, Wire.take(in, COORDINATE_SIZE)),
                new BigInteger(1, Wire.take(in, COORDINATE_SIZE)));
        try {
            ECParameterSpec parameters = parameters();
            requireOnCurve(point, parameters.getCurve());
            return KeyFactory.getInstance("EC")
                    .generatePublic(new ECPublicKeySpec(point, parameters));
        } catch (GeneralSecurityException e) {
            throw new ProtocolException(Reason.BAD_KEY);
        }
    }

    /** Java's own key factory accepts points that are not on the curve. */
    private static void requireOnCurve(ECPoint point, EllipticCurve curve)
            throws ProtocolException {
        Wire.require(!point.equals(ECPoint.POINT_INFINITY), Reason.BAD_KEY);
        BigInteger p = ((ECFieldFp) curve.getField()).getP();
        BigInteger x = point.getAffineX();
        BigInteger y = point.getAffineY();
        Wire.require(x.signum() >= 0 && x.compareTo(p) < 0, Reason.BAD_KEY);
        Wire.require(y.signum() >= 0 && y.compareTo(p) < 0, Reason.BAD_KEY);
        BigInteger right = x.multiply(x).add(curve.getA()).multiply(x).add(curve.getB()).mod(p);
        Wire.require(y.multiply(y).mod(p).equals(right), Reason.BAD_KEY);
    }

    private static void putCoordinate(ByteBuffer out, BigInteger coordinate) {
        byte[] magnitude = coordinate.toByteArray();
        int from = Math.max(0, magnitude.length - COORDINATE_SIZE);
        out.put(new byte[COORDINATE_SIZE - (magnitude.length - from)]);
        out.put(magnitude, from, magnitude.length - from);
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
        ECParameterSpec expected = parameters();
        ECParameterSpec actual = ((ECPublicKey) key).getParams();
        return actual != null
                && expected.getCurve().equals(actual.getCurve())
                && expected.getGenerator().equals(actual.getGenerator())
                && expected.getOrder().equals(actual.getOrder())
                && expected.getCofactor() == actual.getCofactor();
    }

    private static ECParameterSpec parameters() throws GeneralSecurityException {
        AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
        parameters.init(new ECGenParameterSpec("secp256r1"));
        return parameters.getParameterSpec(ECParameterSpec.class);
    }
}
