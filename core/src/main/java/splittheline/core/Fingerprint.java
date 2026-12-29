package splittheline.core;

import java.security.PublicKey;
import java.util.Arrays;
import java.util.Locale;

/**
 * Short codes that two people compare on two screens, such as "7F3A 91C2 04DE 5B18 A6E0". They are
 * the first 80 bits of a SHA-256 digest.
 */
public final class Fingerprint {
    private static final int SIZE = 10;
    private static final int DIGITS_PER_GROUP = 4;

    private Fingerprint() {}

    /** Covers the whole manifest, and with it the issuer's key and every device's key. */
    public static String of(EventManifest manifest) {
        return print(manifest.digest());
    }

    public static String of(PublicKey key) throws ProtocolException {
        return print(Wire.sha256(EcdsaP256.encodePublicKey(key)));
    }

    private static String print(byte[] digest) {
        String hex = Bytes.of(Arrays.copyOf(digest, SIZE)).toString().toUpperCase(Locale.ROOT);
        StringBuilder groups = new StringBuilder();
        for (int at = 0; at < hex.length(); at += DIGITS_PER_GROUP) {
            groups.append(at == 0 ? "" : " ").append(hex, at, at + DIGITS_PER_GROUP);
        }
        return groups.toString();
    }
}
