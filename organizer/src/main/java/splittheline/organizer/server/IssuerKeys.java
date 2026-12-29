package splittheline.organizer.server;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Arrays;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The key pair that signs an event's manifest and tickets. The private half is stored encrypted. What it
 * is encrypted with is a file outside the database, so neither of the two is enough to issue a ticket.
 */
@Component
class IssuerKeys {
    static final String FILE = "event-keys.key";

    private static final int KEY_SIZE = 32;
    private static final int NONCE_SIZE = 12;
    private static final int TAG_BITS = 128;

    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec key;

    IssuerKeys(OrganizerSettings settings, JdbcClient sql) throws IOException {
        Path file = settings.directory().resolve(FILE);
        if (Files.notExists(file)) {
            // A new one could not decrypt anything that is there already.
            if (sql.sql("SELECT EXISTS (SELECT 1 FROM event WHERE issuer_key IS NOT NULL)")
                    .query(Boolean.class).single()) {
                throw new IllegalStateException("there are sealed events, and their key file is missing");
            }
            byte[] fresh = new byte[KEY_SIZE];
            random.nextBytes(fresh);
            writePrivately(file, fresh);
        }
        byte[] stored = Files.readAllBytes(file);
        if (stored.length != KEY_SIZE) {
            throw new IllegalStateException("the key file is damaged");
        }
        key = new SecretKeySpec(stored, "AES");
    }

    static void writePrivately(Path file, byte[] content) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        Files.createFile(file, PosixFilePermissions.asFileAttribute(
                PosixFilePermissions.fromString("rw-------")));
        Files.write(file, content, StandardOpenOption.TRUNCATE_EXISTING);
    }

    static KeyPair generate() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"));
            return generator.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("cannot generate a key", e);
        }
    }

    /** The event is bound to the result, so the key of one event cannot be put in place of another's. */
    byte[] encrypt(PrivateKey issuer, UUID event) {
        byte[] nonce = new byte[NONCE_SIZE];
        random.nextBytes(nonce);
        try {
            byte[] encrypted = cipher(Cipher.ENCRYPT_MODE, nonce, event).doFinal(issuer.getEncoded());
            return ByteBuffer.allocate(nonce.length + encrypted.length)
                    .put(nonce).put(encrypted).array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("cannot encrypt the event's key", e);
        }
    }

    PrivateKey decrypt(byte[] stored, UUID event) {
        try {
            byte[] encoded = cipher(Cipher.DECRYPT_MODE, Arrays.copyOf(stored, NONCE_SIZE), event)
                    .doFinal(stored, NONCE_SIZE, stored.length - NONCE_SIZE);
            return KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(encoded));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("cannot decrypt the event's key", e);
        }
    }

    private Cipher cipher(int mode, byte[] nonce, UUID event) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, nonce));
        cipher.updateAAD(ByteBuffer.allocate(16).putLong(event.getMostSignificantBits())
                .putLong(event.getLeastSignificantBits()).array());
        return cipher;
    }
}
