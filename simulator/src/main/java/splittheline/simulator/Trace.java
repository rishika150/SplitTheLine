package splittheline.simulator;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import splittheline.simulator.TraceEvent.Kind;

/** Everything that has happened, in order. It is only ever added to. */
final class Trace {
    private final List<TraceEvent> events = new ArrayList<>();

    Entry add(int step, Kind kind) {
        return new Entry(step, kind);
    }

    /** The events up to and including this sequence. */
    List<TraceEvent> upTo(int sequence) {
        return List.copyOf(events.subList(0, sequence));
    }

    List<TraceEvent> after(int sequence) {
        return List.copyOf(events.subList(sequence, events.size()));
    }

    int size() {
        return events.size();
    }

    /** An event that is being described. It becomes part of the trace with {@link #seenBy}. */
    final class Entry {
        private final int step;
        private final Kind kind;
        private String scanner;
        private String group;
        private Long ticket;
        private String message;
        private String other;
        private String outcome;
        private String reason;
        private Integer causedBy;
        private String before;
        private String after;
        private Long journalSequence;

        private Entry(int step, Kind kind) {
            this.step = step;
            this.kind = kind;
        }

        Entry scanner(String name) {
            scanner = name;
            return this;
        }

        Entry group(String label) {
            group = label;
            return this;
        }

        Entry ticket(long number) {
            ticket = number;
            return this;
        }

        Entry message(String id) {
            message = id;
            return this;
        }

        Entry other(String name) {
            other = name;
            return this;
        }

        Entry outcome(Enum<?> answer) {
            outcome = answer.name();
            return this;
        }

        Entry reason(String text) {
            reason = text;
            return this;
        }

        Entry causedBy(Integer sequence) {
            causedBy = sequence;
            return this;
        }

        Entry change(String from, String to) {
            before = from;
            after = to;
            return this;
        }

        Entry journaled(Long sequence) {
            journalSequence = sequence;
            return this;
        }

        /** Nobody in the simulated world could notice this. Only the observer knows. */
        int seenByObserverOnly() {
            return seenBy();
        }

        int seenBy(String... viewers) {
            int sequence = events.size() + 1;
            events.add(new TraceEvent(sequence, step, kind, scanner, group, ticket, message, other,
                    outcome, reason, causedBy, before, after, journalSequence, Set.of(viewers)));
            return sequence;
        }
    }
}
