package splittheline.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static splittheline.core.SampleEvent.A;
import static splittheline.core.SampleEvent.BLUE_02;
import static splittheline.core.SampleEvent.E;
import static splittheline.core.SampleEvent.F;
import static splittheline.core.SampleEvent.used;

import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.util.Arrays;
import java.util.function.IntFunction;
import org.junit.jupiter.api.Test;
import splittheline.core.ProtocolException.Reason;

class GrantChainTest {
    private static final byte[] NO_PARENT = new byte[Grant.DIGEST_SIZE];

    private final SampleEvent event = new SampleEvent();

    @Test
    void oneHopSurvivesEncodingAndVerifies() throws Exception {
        byte[] envelope = GrantChain.of(event.sign(event.firstHop(used(19)))).encoded();

        GrantChain received = GrantChain.decode(envelope);

        event.verify(received);
        assertArrayEquals(envelope, received.encoded());
        assertEquals(1 + 107 + 1 + received.hops().get(0).signature().length, envelope.length);
    }

    @Test
    void twoHopsSurviveEncodingAndVerify() throws Exception {
        byte[] envelope = event.twoHops().encoded();

        GrantChain received = GrantChain.decode(envelope);

        event.verify(received);
        assertArrayEquals(envelope, received.encoded());
        assertEquals(2, received.hops().size());
    }

    @Test
    void parentDigestCoversTheUnsignedRecordOnly() throws Exception {
        byte[] envelope = event.twoHops().encoded();
        GrantChain chain = GrantChain.decode(envelope);
        byte[] firstUnsigned = Arrays.copyOfRange(envelope, 1, 1 + 107);

        byte[] expected = MessageDigest.getInstance("SHA-256").digest(firstUnsigned);
        assertArrayEquals(expected, chain.hops().get(1).grant().parentId());

        SignedGrant again = event.sign(chain.hops().get(0).grant());
        assertFalse(Arrays.equals(chain.hops().get(0).signature(), again.signature()));
        event.verify(GrantChain.of(again, chain.hops().get(1)));
    }

    /** Uses the JCA directly so the production verifier is not its own witness. */
    @Test
    void bothSignaturesVerifyWithPlainJca() throws Exception {
        GrantChain chain = event.twoHops();
        for (SignedGrant hop : chain.hops()) {
            Signature jca = Signature.getInstance("SHA256withECDSA");
            jca.initVerify(event.publicKey(hop.grant().source()));
            jca.update(hop.grant().encoded());
            assertTrue(jca.verify(hop.signature()));
        }
    }

    @Test
    void validlySignedChainReachesTheMaximumSize() throws Exception {
        byte[] envelope = event.longestTwoHops().encoded();

        assertEquals(361, GrantChain.MAX_SIZE);
        assertEquals(361, envelope.length);
        event.verify(GrantChain.decode(envelope));
    }

    @Test
    void signatureLengthVariesAndStaysWithinBounds() throws Exception {
        Grant grant = event.firstHop(used());
        int[] lengths = new int[73];
        for (int i = 0; i < 500; i++) {
            byte[] envelope = GrantChain.of(event.sign(grant)).encoded();
            int length = Byte.toUnsignedInt(envelope[1 + 107]);
            assertEquals(1 + 107 + 1 + length, envelope.length);
            lengths[length]++;
        }
        assertTrue(Arrays.stream(lengths).filter(count -> count > 0).count() > 1);
    }

    @Test
    void changingAnyByteIsRejected() throws Exception {
        byte[] envelope = event.twoHops().encoded();
        for (int i = 0; i < envelope.length; i++) {
            byte[] tampered = envelope.clone();
            tampered[i] ^= 0x01;
            assertThrows(ProtocolException.class, () -> event.verify(GrantChain.decode(tampered)),
                    "byte " + i);
        }
    }

    @Test
    void changedPayloadFailsItsSignature() throws Exception {
        SignedGrant original = event.sign(event.firstHop(used(19)));
        SignedGrant forged = new SignedGrant(event.firstHop(used(19)), original.signature());

        assertRejected(Reason.BAD_SIGNATURE, GrantChain.of(forged));
    }

    @Test
    void everyTruncationIsRejected() throws Exception {
        byte[] envelope = event.twoHops().encoded();
        for (int size = 0; size < envelope.length; size++) {
            byte[] truncated = Arrays.copyOf(envelope, size);
            assertThrows(ProtocolException.class, () -> GrantChain.decode(truncated),
                    "size " + size);
        }
    }

    @Test
    void trailingBytesAreRejected() throws Exception {
        for (byte[] envelope : new byte[][] {
            GrantChain.of(event.sign(event.firstHop(used()))).encoded(),
            event.twoHops().encoded(),
            event.longestTwoHops().encoded()
        }) {
            assertUndecodable(Reason.BAD_LENGTH, Arrays.copyOf(envelope, envelope.length + 1));
        }
    }

    @Test
    void hopCountMustBeOneOrTwo() throws Exception {
        for (int count : new int[] {0, 3, 0xFF}) {
            byte[] envelope = event.twoHops().encoded();
            envelope[0] = (byte) count;
            assertUndecodable(Reason.BAD_COUNT, envelope);
        }
    }

    @Test
    void nonCanonicalSignatureEncodingIsRejected() throws Exception {
        byte[] der = event.signWithLongestSignature(event.firstHop(used())).signature();
        // Drop the sign byte of r, which makes it negative.
        byte[] negative = new byte[der.length - 1];
        System.arraycopy(der, 0, negative, 0, 4);
        System.arraycopy(der, 5, negative, 4, der.length - 5);
        negative[1]--;
        negative[3]--;
        // A zero before a byte that does not need one.
        byte[] padded = {0x30, 7, 2, 2, 0, 1, 2, 1, 1};
        byte[] zero = {0x30, 6, 2, 1, 0, 2, 1, 1};
        byte[] trailing = {0x30, 7, 2, 1, 1, 2, 1, 1, 0};

        for (byte[] encoding : new byte[][] {negative, padded, zero, trailing, {}, new byte[73]}) {
            assertEquals(Reason.BAD_SIGNATURE_ENCODING, assertThrows(ProtocolException.class,
                    () -> EcdsaP256.requireCanonicalDer(encoding)).reason());
        }
        EcdsaP256.requireCanonicalDer(new byte[] {0x30, 6, 2, 1, 1, 2, 1, 1});
    }

    @Test
    void wrongUnknownAndUnsuitableKeysAreRejected() throws Exception {
        GrantChain chain = event.twoHops();

        assertRejected(Reason.BAD_SIGNATURE, chain, device -> event.publicKey(F));
        assertRejected(Reason.UNKNOWN_DEVICE, chain,
                device -> device == E ? null : event.publicKey(device));
        PublicKey p384 = SampleEvent.newKeyPair("secp384r1").getPublic();
        assertRejected(Reason.UNSUITABLE_KEY, chain, device -> p384);
    }

    @Test
    void chainMustMatchTheTrustedManifestGroupAndOwner() throws Exception {
        GrantChain chain = event.twoHops();

        assertReason(Reason.WRONG_MANIFEST, () ->
                chain.verify(event.randomBytes(32), BLUE_02, A, event::publicKey));
        assertReason(Reason.WRONG_GROUP, () ->
                chain.verify(event.manifestDigest(), BLUE_02 + 1, A, event::publicKey));
        assertReason(Reason.WRONG_SOURCE, () ->
                chain.verify(event.manifestDigest(), BLUE_02, E, event::publicKey));
    }

    /** Every hop below is correctly signed by its source, so only the chain rules can object. */
    @Test
    void correctlySignedButInvalidSecondHopsAreRejected() throws Exception {
        SignedGrant first = event.sign(event.firstHop(used(19)));
        byte[] parent = first.grant().id();

        assertRejected(Reason.BAD_HOP, chain(first, 1, E, F, parent, used(19)));
        assertRejected(Reason.WRONG_SOURCE, chain(first, 2, F, E, parent, used(19)));
        assertRejected(Reason.REPEATED_HOLDER, chain(first, 2, E, A, parent, used(19)));
        assertRejected(Reason.BAD_PARENT, chain(first, 2, E, F, NO_PARENT, used(19)));
        assertRejected(Reason.USED_BIT_CLEARED, chain(first, 2, E, F, parent, used(20)));
        event.verify(chain(first, 2, E, F, parent, used(19)));
    }

    @Test
    void firstHopMustNotNameAParentOrSkipAhead() throws Exception {
        Grant orphan = grant(1, A, E, event.randomBytes(32), used());
        Grant skipped = grant(2, A, E, NO_PARENT, used());

        assertRejected(Reason.BAD_PARENT, GrantChain.of(event.sign(orphan)));
        assertRejected(Reason.BAD_HOP, GrantChain.of(event.sign(skipped)));
    }

    @Test
    void signingWithAnotherDevicesKeyIsRejected() throws Exception {
        PrivateKey other = event.privateKey(E);
        SignedGrant forged = SignedGrant.sign(event.firstHop(used()), other);

        assertRejected(Reason.BAD_SIGNATURE, GrantChain.of(forged));
    }

    private Grant grant(int hop, int source, int destination, byte[] parent, byte[] bitmap)
            throws ProtocolException {
        return Grant.create(event.manifestDigest(), BLUE_02, hop, source, destination,
                event.randomBytes(16), parent, bitmap);
    }

    private GrantChain chain(
            SignedGrant first, int hop, int source, int destination, byte[] parent, byte[] bitmap)
            throws Exception {
        return GrantChain.of(first, event.sign(grant(hop, source, destination, parent, bitmap)));
    }

    private void assertRejected(Reason reason, GrantChain chain) {
        assertRejected(reason, chain, event::publicKey);
    }

    private void assertRejected(Reason reason, GrantChain chain, IntFunction<PublicKey> keys) {
        assertReason(reason, () -> chain.verify(event.manifestDigest(), BLUE_02, A, keys));
    }

    private static void assertUndecodable(Reason reason, byte[] envelope) {
        assertReason(reason, () -> GrantChain.decode(envelope));
    }

    private static void assertReason(
            Reason reason, org.junit.jupiter.api.function.Executable action) {
        assertEquals(reason, assertThrows(ProtocolException.class, action).reason());
    }
}
