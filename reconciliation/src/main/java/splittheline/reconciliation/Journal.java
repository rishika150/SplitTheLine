package splittheline.reconciliation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import splittheline.core.Bytes;
import splittheline.core.FinalHead;
import splittheline.core.JournalEntry;

/** Puts one phone's entries in order by their digests, and finds where they part or are missing. */
final class Journal {
    private static final Bytes START = Bytes.of(new byte[32]);

    final int device;
    /** All of them, by sequence and then by digest. */
    final List<JournalEntry> entries;
    /** The one unbroken line from the first entry on. It ends before the first fork or gap. */
    final List<JournalEntry> unbroken = new ArrayList<>();
    final List<Report.Range> missing = new ArrayList<>();
    /** Where two histories part, with the entries that show it. */
    final Map<Long, List<JournalEntry>> forks = new TreeMap<>();
    /** The signed ends if they conflict with each other or with the entries, and nothing otherwise. */
    final Set<Long> conflictingEnds = new TreeSet<>();
    private final List<FinalHead> heads;

    Journal(int device, DeviceEvidence evidence) {
        this.device = device;
        this.entries = evidence.entries().stream().distinct()
                .sorted(Comparator.comparingLong(JournalEntry::sequence)
                        .thenComparing(entry -> entry.digest().toString()))
                .toList();
        this.heads = distinct(evidence.finalHeads());
        findUnbroken();
        findForks();
        findMissing();
        checkEnds();
    }

    private static List<FinalHead> distinct(List<FinalHead> heads) {
        Map<String, FinalHead> byContent = new TreeMap<>();
        for (FinalHead head : heads) {
            byContent.putIfAbsent(head.sequence() + " " + head.digest(), head);
        }
        return List.copyOf(byContent.values());
    }

    private void findUnbroken() {
        Map<Bytes, List<JournalEntry>> next = new HashMap<>();
        for (JournalEntry entry : entries) {
            next.computeIfAbsent(entry.previousDigest(), digest -> new ArrayList<>()).add(entry);
        }
        Bytes last = START;
        while (next.getOrDefault(last, List.of()).size() == 1) {
            JournalEntry entry = next.get(last).get(0);
            unbroken.add(entry);
            last = entry.digest();
        }
    }

    /**
     * Two entries with one sequence are two histories. So is an entry whose predecessor has another
     * digest than the entry that is there.
     */
    private void findForks() {
        Map<Long, List<JournalEntry>> bySequence = new TreeMap<>();
        for (JournalEntry entry : entries) {
            bySequence.computeIfAbsent(entry.sequence(), sequence -> new ArrayList<>()).add(entry);
        }
        Set<Bytes> known = new HashSet<>();
        entries.forEach(entry -> known.add(entry.digest()));
        for (Map.Entry<Long, List<JournalEntry>> place : bySequence.entrySet()) {
            List<JournalEntry> before = bySequence.getOrDefault(place.getKey() - 1, List.of());
            if (place.getValue().size() > 1) {
                forks.put(place.getKey(), place.getValue());
            } else if (!before.isEmpty() && !known.contains(place.getValue().get(0).previousDigest())) {
                List<JournalEntry> shown = new ArrayList<>(before);
                shown.addAll(place.getValue());
                forks.put(place.getKey() - 1, shown);
            }
        }
    }

    private void findMissing() {
        TreeSet<Long> present = new TreeSet<>();
        entries.forEach(entry -> present.add(entry.sequence()));
        long last = present.isEmpty() ? 0 : present.last();
        for (FinalHead head : heads) {
            last = Math.max(last, head.sequence());
        }
        long expected = 1;
        for (long sequence : present) {
            if (sequence > expected) {
                missing.add(new Report.Range(expected, sequence - 1));
            }
            expected = sequence + 1;
        }
        if (expected <= last) {
            missing.add(new Report.Range(expected, last));
        }
    }

    private void checkEnds() {
        for (FinalHead head : heads) {
            boolean another = entries.stream().anyMatch(entry -> entry.sequence() == head.sequence()
                    && !entry.digest().equals(head.digest()));
            boolean goesOn = entries.stream().anyMatch(entry -> entry.sequence() > head.sequence());
            boolean isNoEnd = entries.stream().anyMatch(entry -> entry.digest().equals(head.digest())
                    && entry.kind() != JournalEntry.Kind.CLOSED);
            if (heads.size() > 1 || another || goesOn || isNoEnd) {
                conflictingEnds.add(head.sequence());
            }
        }
    }

    boolean isConflicting() {
        return !forks.isEmpty() || !conflictingEnds.isEmpty();
    }

    /** Nothing can be missing, and nothing can come after it. */
    boolean isComplete() {
        return !isConflicting() && missing.isEmpty() && heads.size() == 1
                && unbroken.size() == entries.size()
                && !unbroken.isEmpty()
                && unbroken.get(unbroken.size() - 1).digest().equals(heads.get(0).digest());
    }

    long lastKnown() {
        return entries.isEmpty() ? 0 : entries.get(entries.size() - 1).sequence();
    }

    Report.Journal state() {
        if (isConflicting()) {
            return Report.Journal.CONFLICTING;
        }
        if (isComplete()) {
            return Report.Journal.COMPLETE;
        }
        if (entries.isEmpty() && heads.isEmpty()) {
            return Report.Journal.NONE;
        }
        return missing.isEmpty() ? Report.Journal.OPEN : Report.Journal.GAPS;
    }

    OptionalLong signedEnd() {
        Optional<FinalHead> last = heads.stream()
                .max(Comparator.comparingLong(FinalHead::sequence));
        return last.isPresent() ? OptionalLong.of(last.get().sequence()) : OptionalLong.empty();
    }
}
