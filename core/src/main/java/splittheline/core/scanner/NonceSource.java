package splittheline.core.scanner;

import java.security.SecureRandom;
import splittheline.core.Grant;

/** Supplies a fresh 16-byte nonce for each new request. */
@FunctionalInterface
public interface NonceSource {
    byte[] next();

    static NonceSource secure() {
        SecureRandom random = new SecureRandom();
        return () -> {
            byte[] nonce = new byte[Grant.NONCE_SIZE];
            random.nextBytes(nonce);
            return nonce;
        };
    }
}
