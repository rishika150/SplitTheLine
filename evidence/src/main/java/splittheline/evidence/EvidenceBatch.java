package splittheline.evidence;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import splittheline.core.Bytes;
import splittheline.core.EventManifest;
import splittheline.core.FinalHead;
import splittheline.core.JournalEntry;
import splittheline.core.ProtocolException;
import splittheline.core.RecordSigner;
import splittheline.evidence.EvidenceException.Problem;

/**
 * Some consecutive entries of one phone's journal, some refused scans, and the signed end of the journal
 * if the phone has closed. The phone signs all of it.
 *
 * <pre>
 * size field
 *    4 "STLE"
 *    1 version, 1
 *   32 manifest digest
 *    2 device
 *   32 digest of the entry before the first one, zero if there is none
 *    8 sequence of the first entry, zero without entries
 *    2 entry count, at most 100
 *      per entry: 1 kind, 32 operation ID, 2 body size, body
 *    2 refused scan count, at most 100
 *      per scan: 8 number, 8 last entry before it, 1 reason, 4 ticket or zero
 *    1 size of the signed final head, zero without one
 *      signed final head
 *    1 signature size
 *      signature over everything above
 * </pre>
 *
 * <p>The entries carry no digests of their own. They follow from the content, so an entry cannot come
 * with a digest that does not fit it.
 */
public final class EvidenceBatch {
    public static final int MAX_ENTRIES = 100;
    public static final int MAX_REFUSALS = 100;

    private static final byte[] MAGIC = "STLE".getBytes(StandardCharsets.US_ASCII);
    private static final byte VERSION = 1;
    private static final int DIGEST_SIZE = 32;
    private static final int MAX_BODY_SIZE = 1_024;

    private final EventManifest manifest;
    private final int device;
    private final List<JournalEntry> entries;
    private final List<RefusedScan> refusals;
    private final Optional<FinalHead> finalHead;
    private final byte[] encoded;

    private EvidenceBatch(
            EventManifest manifest, int device, List<JournalEntry> entries,
            List<RefusedScan> refusals, Optional<FinalHead> finalHead, byte[] encoded) {
        this.manifest = manifest;
        this.device = device;
        this.entries = List.copyOf(entries);
        this.refusals = List.copyOf(refusals);
        this.finalHead = finalHead;
        this.encoded = encoded;
    }

    /** @param entries consecutive, and exactly as the phone has them */
    public static EvidenceBatch create(
            EventManifest manifest, int device, List<JournalEntry> entries,
            List<RefusedScan> refusals, Optional<FinalHead> finalHead, RecordSigner signer)
            throws GeneralSecurityException {
        if (entries.size() > MAX_ENTRIES || refusals.size() > MAX_REFUSALS) {
            throw new IllegalArgumentException("too much for one batch");
        }
        for (int i = 1; i < entries.size(); i++) {
            if (!entries.get(i).follows(entries.get(i - 1), manifest, device)) {
                throw new IllegalArgumentException("the entries are not consecutive");
            }
        }
        byte[] head = finalHead.map(FinalHead::encoded).orElse(new byte[0]);
        int size = MAGIC.length + 1 + DIGEST_SIZE + 2 + DIGEST_SIZE + 8 + 2 + 2 + 1 + head.length
                + refusals.size() * (8 + 8 + 1 + 4);
        for (JournalEntry entry : entries) {
            size += 1 + DIGEST_SIZE + 2 + entry.body().size();
        }
        ByteBuffer out = ByteBuffer.allocate(size)
                .put(MAGIC).put(VERSION).put(manifest.digest()).putShort((short) device)
                .put(entries.isEmpty()
                        ? new byte[DIGEST_SIZE] : entries.get(0).previousDigest().toByteArray())
                .putLong(entries.isEmpty() ? 0 : entries.get(0).sequence())
                .putShort((short) entries.size());
        for (JournalEntry entry : entries) {
            out.put((byte) entry.kind().code()).put(entry.operationId().toByteArray())
                    .putShort((short) entry.body().size()).put(entry.body().toByteArray());
        }
        out.putShort((short) refusals.size());
        for (RefusedScan refusal : refusals) {
            out.putLong(refusal.number()).putLong(refusal.afterSequence())
                    .put((byte) refusal.reason().code())
                    .putInt((int) (long) refusal.ticket().orElse(0L));
        }
        out.put((byte) head.length).put(head);
        byte[] signature = signer.sign(out.array());
        byte[] encoded = ByteBuffer.allocate(size + 1 + signature.length)
                .put(out.array()).put((byte) signature.length).put(signature).array();
        return new EvidenceBatch(manifest, device, entries, refusals, finalHead, encoded);
    }

    /**
     * Everything that a phone has, in as many batches as it takes. The final head is in the last one.
     * There is always at least one batch, so that a phone with nothing to tell can say so.
     */
    public static List<EvidenceBatch> split(
            EventManifest manifest, int device, List<JournalEntry> entries,
            List<RefusedScan> refusals, Optional<FinalHead> finalHead, RecordSigner signer)
            throws GeneralSecurityException {
        List<EvidenceBatch> batches = new ArrayList<>();
        int entry = 0;
        int refusal = 0;
        do {
            int entryEnd = Math.min(entries.size(), entry + MAX_ENTRIES);
            int refusalEnd = Math.min(refusals.size(), refusal + MAX_REFUSALS);
            boolean last = entryEnd == entries.size() && refusalEnd == refusals.size();
            batches.add(create(manifest, device, entries.subList(entry, entryEnd),
                    refusals.subList(refusal, refusalEnd), last ? finalHead : Optional.empty(),
                    signer));
            entry = entryEnd;
            refusal = refusalEnd;
        } while (entry < entries.size() || refusal < refusals.size());
        return batches;
    }

    /** Reads a batch, and refuses it unless a device of this event has signed exactly these bytes. */
    public static EvidenceBatch open(byte[] encoded, EventManifest manifest)
            throws EvidenceException {
        try {
            return open(ByteBuffer.wrap(encoded), encoded, manifest);
        } catch (BufferUnderflowException | IllegalArgumentException e) {
            throw new EvidenceException(Problem.MALFORMED, "it is incomplete", e);
        }
    }

    private static EvidenceBatch open(ByteBuffer in, byte[] encoded, EventManifest manifest)
            throws EvidenceException {
        require(Arrays.equals(take(in, MAGIC.length), MAGIC) && in.get() == VERSION,
                Problem.MALFORMED, "it is not evidence of this version");
        require(Arrays.equals(take(in, DIGEST_SIZE), manifest.digest()),
                Problem.WRONG_EVENT, "it names another event");
        int device = Short.toUnsignedInt(in.getShort());
        require(manifest.keyOf(device) != null, Problem.UNKNOWN_DEVICE, "it names no device");

        byte[] previous = take(in, DIGEST_SIZE);
        long first = in.getLong();
        int count = Short.toUnsignedInt(in.getShort());
        require(count <= MAX_ENTRIES && (count == 0) == (first == 0) && first >= 0,
                Problem.MALFORMED, "it has too many entries, or none where it names one");
        require(first == 1 == (count > 0 && Arrays.equals(previous, new byte[DIGEST_SIZE])),
                Problem.MALFORMED, "only the first entry has nothing before it");
        List<JournalEntry> entries = new ArrayList<>(count);
        JournalEntry last = first <= 1 ? null : before(first, previous);
        for (int i = 0; i < count; i++) {
            JournalEntry.Kind kind = JournalEntry.Kind.of(in.get());
            byte[] operationId = take(in, DIGEST_SIZE);
            int bodySize = Short.toUnsignedInt(in.getShort());
            require(bodySize <= MAX_BODY_SIZE, Problem.MALFORMED, "an entry is too large");
            last = JournalEntry.after(last, manifest, device, kind, operationId, take(in, bodySize));
            entries.add(last);
        }

        int refusedCount = Short.toUnsignedInt(in.getShort());
        require(refusedCount <= MAX_REFUSALS, Problem.MALFORMED, "it has too many refused scans");
        List<RefusedScan> refusals = new ArrayList<>(refusedCount);
        for (int i = 0; i < refusedCount; i++) {
            long number = in.getLong();
            long after = in.getLong();
            RefusedScan.Reason reason = RefusedScan.Reason.of(in.get());
            long ticket = Integer.toUnsignedLong(in.getInt());
            refusals.add(new RefusedScan(number, after, reason,
                    ticket == 0 ? Optional.empty() : Optional.of(ticket)));
        }

        byte[] head = take(in, Byte.toUnsignedInt(in.get()));
        int signedSize = in.position();
        byte[] signature = take(in, Byte.toUnsignedInt(in.get()));
        require(!in.hasRemaining() && signature.length <= Signing.MAX_SIGNATURE_SIZE,
                Problem.MALFORMED, "there is something after it");
        Signing.verify(manifest.keyOf(device), Arrays.copyOf(encoded, signedSize), signature);
        return new EvidenceBatch(manifest, device, entries, refusals,
                head.length == 0 ? Optional.empty() : Optional.of(finalHead(head, device, manifest)),
                encoded.clone());
    }

    /** Stands in for an entry of which only the digest is known. */
    private static JournalEntry before(long first, byte[] digest) {
        Bytes unknown = Bytes.of(new byte[DIGEST_SIZE]);
        return new JournalEntry(first - 1, unknown, JournalEntry.Kind.ENROLLED, unknown,
                Bytes.of(new byte[0]), Bytes.of(digest));
    }

    private static FinalHead finalHead(byte[] signed, int device, EventManifest manifest)
            throws EvidenceException {
        try {
            FinalHead head = FinalHead.decode(signed);
            head.verify(manifest);
            require(head.device() == device, Problem.MALFORMED, "the end is of another device");
            return head;
        } catch (ProtocolException e) {
            throw new EvidenceException(Problem.MALFORMED, "its final head does not verify", e);
        }
    }

    private static byte[] take(ByteBuffer in, int size) {
        byte[] bytes = new byte[size];
        in.get(bytes);
        return bytes;
    }

    private static void require(boolean condition, Problem problem, String message)
            throws EvidenceException {
        if (!condition) {
            throw new EvidenceException(problem, message);
        }
    }

    public EventManifest manifest() {
        return manifest;
    }

    public int device() {
        return device;
    }

    public List<JournalEntry> entries() {
        return entries;
    }

    public List<RefusedScan> refusals() {
        return refusals;
    }

    public Optional<FinalHead> finalHead() {
        return finalHead;
    }

    public byte[] encoded() {
        return encoded.clone();
    }
}
