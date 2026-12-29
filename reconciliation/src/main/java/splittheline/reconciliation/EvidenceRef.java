package splittheline.reconciliation;

import java.util.Comparator;
import splittheline.core.Bytes;
import splittheline.core.JournalEntry;

/** One journal entry as evidence. The digest tells apart two that claim the same place. */
public record EvidenceRef(int device, long sequence, JournalEntry.Kind kind, Bytes digest)
        implements Comparable<EvidenceRef> {
    private static final Comparator<EvidenceRef> ORDER = Comparator
            .comparingInt(EvidenceRef::device)
            .thenComparingLong(EvidenceRef::sequence)
            .thenComparing(ref -> ref.digest().toString());

    static EvidenceRef to(int device, JournalEntry entry) {
        return new EvidenceRef(device, entry.sequence(), entry.kind(), entry.digest());
    }

    @Override
    public int compareTo(EvidenceRef other) {
        return ORDER.compare(this, other);
    }
}
