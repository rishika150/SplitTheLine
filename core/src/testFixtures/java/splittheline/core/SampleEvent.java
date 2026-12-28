package splittheline.core;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.util.Map;

/** A made-up event with three devices whose keys exist only in this process. */
public final class SampleEvent {
    public static final int A = 1;
    public static final int E = 5;
    public static final int F = 6;
    public static final long BLUE_02 = 1;

    private static final int LONGEST_SIGNATURE_ATTEMPTS = 1_000;

    private final SecureRandom random = new SecureRandom();
    private final byte[] manifestDigest = randomBytes(Grant.DIGEST_SIZE);
    private final Map<Integer, KeyPair> keys =
            Map.of(A, newKeyPair("secp256r1"), E, newKeyPair("secp256r1"), F, newKeyPair("secp256r1"));

    public static KeyPair newKeyPair(String curve) {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec(curve));
            return generator.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A bitmap with the given bits set. */
    public static byte[] used(int... bits) {
        byte[] bitmap = new byte[Grant.BITMAP_SIZE];
        for (int bit : bits) {
            bitmap[bit / 8] |= (byte) (1 << (bit % 8));
        }
        return bitmap;
    }

    public byte[] manifestDigest() {
        return manifestDigest.clone();
    }

    public PublicKey publicKey(int device) {
        KeyPair pair = keys.get(device);
        return pair == null ? null : pair.getPublic();
    }

    public PrivateKey privateKey(int device) {
        return keys.get(device).getPrivate();
    }

    public byte[] randomBytes(int size) {
        byte[] bytes = new byte[size];
        random.nextBytes(bytes);
        return bytes;
    }

    /** A hands Blue 02 to E. */
    public Grant firstHop(byte[] bitmap) throws ProtocolException {
        return Grant.create(manifestDigest, BLUE_02, 1, A, E,
                randomBytes(Grant.NONCE_SIZE), new byte[Grant.DIGEST_SIZE], bitmap);
    }

    /** E hands the same group on to F. */
    public Grant secondHop(Grant first, byte[] bitmap) throws ProtocolException {
        return Grant.create(manifestDigest, BLUE_02, 2, E, F,
                randomBytes(Grant.NONCE_SIZE), first.id(), bitmap);
    }

    public SignedGrant sign(Grant grant) throws GeneralSecurityException, ProtocolException {
        return SignedGrant.sign(grant, privateKey(grant.source()));
    }

    public GrantChain twoHops() throws GeneralSecurityException, ProtocolException {
        SignedGrant first = sign(firstHop(used(19)));
        return GrantChain.of(first, sign(secondHop(first.grant(), used(19, 20))));
    }

    /**
     * Signs again until ECDSA happens to give a signature of the longest DER length, about one time
     * in four. The result is an ordinary signature. Nothing is padded.
     */
    public SignedGrant signWithLongestSignature(Grant grant)
            throws GeneralSecurityException, ProtocolException {
        for (int i = 0; i < LONGEST_SIGNATURE_ATTEMPTS; i++) {
            SignedGrant signed = sign(grant);
            if (signed.signature().length == EcdsaP256.MAX_SIGNATURE_SIZE) {
                return signed;
            }
        }
        throw new IllegalStateException("no 72-byte signature was produced");
    }

    public GrantChain longestTwoHops() throws GeneralSecurityException, ProtocolException {
        SignedGrant first = signWithLongestSignature(firstHop(used(19)));
        return GrantChain.of(
                first, signWithLongestSignature(secondHop(first.grant(), used(19, 20))));
    }

    public void verify(GrantChain chain) throws ProtocolException {
        chain.verify(manifestDigest, BLUE_02, A, this::publicKey);
    }
}
