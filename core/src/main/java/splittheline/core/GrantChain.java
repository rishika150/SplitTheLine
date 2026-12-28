package splittheline.core;

import java.nio.ByteBuffer;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntFunction;
import splittheline.core.ProtocolException.Reason;

/**
 * One or two signed grants as carried between devices: a count byte, then for each hop the unsigned
 * grant, a signature length byte and the DER signature.
 */
public final class GrantChain {
    public static final int MAX_SIZE =
            1 + Grant.MAX_HOPS * (Grant.SIZE + 1 + EcdsaP256.MAX_SIGNATURE_SIZE);

    private final List<SignedGrant> hops;

    private GrantChain(List<SignedGrant> hops) {
        this.hops = List.copyOf(hops);
    }

    public static GrantChain of(SignedGrant first) {
        return new GrantChain(List.of(first));
    }

    public static GrantChain of(SignedGrant first, SignedGrant second) {
        return new GrantChain(List.of(first, second));
    }

    /** Checks structure only. A decoded chain is untrusted until {@link #verify} succeeds. */
    public static GrantChain decode(byte[] envelope) throws ProtocolException {
        if (envelope.length == 0 || envelope.length > MAX_SIZE) {
            throw new ProtocolException(Reason.BAD_LENGTH);
        }
        ByteBuffer in = ByteBuffer.wrap(envelope);
        int count = in.get();
        if (count < 1 || count > Grant.MAX_HOPS) {
            throw new ProtocolException(Reason.BAD_COUNT);
        }
        List<SignedGrant> hops = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            Grant grant = Grant.decode(take(in, Grant.SIZE));
            int signatureSize = Byte.toUnsignedInt(take(in, 1)[0]);
            hops.add(new SignedGrant(grant, take(in, signatureSize)));
        }
        if (in.hasRemaining()) {
            throw new ProtocolException(Reason.BAD_LENGTH);
        }
        return new GrantChain(hops);
    }

    public byte[] encoded() {
        ByteBuffer out = ByteBuffer.allocate(MAX_SIZE).put((byte) hops.size());
        for (SignedGrant hop : hops) {
            byte[] signature = hop.signature();
            out.put(hop.grant().encoded()).put((byte) signature.length).put(signature);
        }
        return Arrays.copyOf(out.array(), out.position());
    }

    public List<SignedGrant> hops() {
        return hops;
    }

    /**
     * Checks every hop against facts the receiver already trusts. Success does not permit an import.
     * The caller must still check that the last destination is this device, that the last nonce is
     * its outstanding request, that no earlier import conflicts, and that a short last group has no
     * bits set beyond its tickets. Those need local state or the manifest.
     *
     * @param owner the device the manifest names as the group's first holder
     * @param deviceKeys enrolled public keys by device, null when the device is unknown
     */
    public void verify(
            byte[] manifestDigest, long group, int owner, IntFunction<PublicKey> deviceKeys)
            throws ProtocolException {
        int holder = owner;
        byte[] parent = new byte[Grant.DIGEST_SIZE];
        byte[] used = new byte[Grant.BITMAP_SIZE];
        Set<Integer> holders = new HashSet<>(Set.of(owner));

        for (int i = 0; i < hops.size(); i++) {
            Grant grant = hops.get(i).grant();
            require(Arrays.equals(grant.manifestDigest(), manifestDigest), Reason.WRONG_MANIFEST);
            require(grant.group() == group, Reason.WRONG_GROUP);
            require(grant.hop() == i + 1, Reason.BAD_HOP);
            require(grant.source() == holder, Reason.WRONG_SOURCE);
            require(holders.add(grant.destination()), Reason.REPEATED_HOLDER);
            require(Arrays.equals(grant.parentId(), parent), Reason.BAD_PARENT);
            require(containsAll(grant.bitmap(), used), Reason.USED_BIT_CLEARED);

            PublicKey key = deviceKeys.apply(grant.source());
            require(key != null, Reason.UNKNOWN_DEVICE);
            EcdsaP256.verify(key, grant.encoded(), hops.get(i).signature());

            holder = grant.destination();
            parent = grant.id();
            used = grant.bitmap();
        }
    }

    private static boolean containsAll(byte[] bitmap, byte[] earlier) {
        for (int i = 0; i < bitmap.length; i++) {
            if ((earlier[i] & ~bitmap[i]) != 0) {
                return false;
            }
        }
        return true;
    }

    private static byte[] take(ByteBuffer in, int size) throws ProtocolException {
        if (in.remaining() < size) {
            throw new ProtocolException(Reason.BAD_LENGTH);
        }
        byte[] out = new byte[size];
        in.get(out);
        return out;
    }

    private static void require(boolean condition, Reason reason) throws ProtocolException {
        if (!condition) {
            throw new ProtocolException(reason);
        }
    }
}
