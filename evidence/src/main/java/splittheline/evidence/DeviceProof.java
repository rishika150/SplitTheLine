package splittheline.evidence;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.PublicKey;
import splittheline.core.RecordSigner;

/**
 * Shows an organizer's server that whoever is calling has a certain private key now. It signs a
 * challenge that the server has just made up, together with what the call is about.
 */
public final class DeviceProof {
    public static final int CHALLENGE_SIZE = 32;

    public enum Purpose {
        /** The content is the device's own public key. */
        PAIRING("split-the-line pairing 1\n"),
        /** The content is the method, the address and the body of a request. */
        REQUEST("split-the-line request 1\n");

        private final String context;

        Purpose(String context) {
            this.context = context;
        }
    }

    private DeviceProof() {}

    public static byte[] sign(
            Purpose purpose, byte[] challenge, byte[] content, RecordSigner device)
            throws GeneralSecurityException {
        return device.sign(message(purpose, challenge, content));
    }

    public static void verify(
            Purpose purpose, byte[] challenge, byte[] content, PublicKey key, byte[] proof)
            throws EvidenceException {
        Signing.verify(key, message(purpose, challenge, content), proof);
    }

    /** What a {@link Purpose#REQUEST} signs. */
    public static byte[] request(String method, String path, byte[] body) {
        byte[] line = (method + " " + path + "\n").getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(line.length + body.length).put(line).put(body).array();
    }

    private static byte[] message(Purpose purpose, byte[] challenge, byte[] content) {
        if (challenge.length != CHALLENGE_SIZE) {
            throw new IllegalArgumentException("a challenge has 32 bytes");
        }
        byte[] context = purpose.context.getBytes(StandardCharsets.US_ASCII);
        byte[] digest = Signing.sha256(content);
        return ByteBuffer.allocate(context.length + challenge.length + digest.length)
                .put(context).put(challenge).put(digest).array();
    }
}
