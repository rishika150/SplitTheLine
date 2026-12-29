package splittheline.reconciliation;

import java.util.Comparator;
import java.util.List;
import java.util.OptionalInt;
import java.util.OptionalLong;

/**
 * Something that stands between an event and a clean result.
 *
 * @param device the phone it is about
 * @param lane index of the group it is about
 * @param ticket the ticket it is about
 * @param facts what else is needed to say what it is. What they mean depends on the kind.
 * @param evidence the entries that show it, in the order of phones and sequences
 */
public record Incident(
        Kind kind, OptionalInt device, OptionalLong lane, OptionalLong ticket, List<Long> facts,
        List<EvidenceRef> evidence) {

    static final Comparator<Incident> ORDER = Comparator.comparing(Incident::kind)
            .thenComparing(Incident::key);

    public enum Weight {
        /** Records disagree with each other or with the rules. More evidence cannot undo that. */
        CONTRADICTION,
        /** Something has not arrived yet. It is no sign that anything went wrong. */
        MISSING
    }

    public enum Kind {
        /** One ticket was let in more than once. */
        DUPLICATE_ADMISSION(Weight.CONTRADICTION),
        /** The holder of a lane gave it to two phones. Facts: the phones. */
        CONFLICTING_GRANTS(Weight.CONTRADICTION),
        /** One phone has two different histories. Fact: the sequence at which they part. */
        FORKED_JOURNAL(Weight.CONTRADICTION),
        /** A phone signed two ends, or one that its journal does not lead to. Facts: the sequences. */
        CONFLICTING_END(Weight.CONTRADICTION),
        /** Entries that no phone could have written by the rules, or whose message is not genuine. */
        IMPOSSIBLE_ENTRY(Weight.CONTRADICTION),
        /** A lane was handed over without telling that these tickets were used. Facts: the tickets. */
        USED_TICKETS_LOST(Weight.CONTRADICTION),
        /** A complete journal does not contain a handover that its phone has signed. Fact: the recipient. */
        HANDOVER_NOT_RECORDED(Weight.CONTRADICTION),
        /** A complete journal does not contain a lane that its phone has confirmed. Fact: the source. */
        RECEIPT_WITHOUT_IMPORT(Weight.CONTRADICTION),

        /** Nothing has arrived from this phone. */
        NO_JOURNAL(Weight.MISSING),
        /** Facts: first and last missing sequence of each gap, one pair after the other. */
        MISSING_ENTRIES(Weight.MISSING),
        /** The phone has not closed, so there may be more. Fact: the last known sequence. */
        NOT_CLOSED(Weight.MISSING),
        /** A lane was given away, and nothing shows that it arrived. Facts: source, recipient. */
        HANDOVER_NOT_RECEIVED(Weight.MISSING),
        /** Tickets that were used by the time of a handover, admitted by nobody knows whom. */
        UNEXPLAINED_USE(Weight.MISSING),
        /**
         * A spare has asked for a lane and waits, so it cannot close. Facts: whom it asked, and 1 if the
         * lane is finished, so that no answer can come any more.
         */
        OPEN_REQUEST(Weight.MISSING);

        private final Weight weight;

        Kind(Weight weight) {
            this.weight = weight;
        }

        public Weight weight() {
            return weight;
        }
    }

    public Incident {
        facts = List.copyOf(facts);
        evidence = evidence.stream().distinct().sorted().toList();
    }

    /**
     * The same for the same matter, however much evidence there is for it by now. So it can be followed
     * while evidence arrives.
     */
    public String key() {
        StringBuilder key = new StringBuilder(kind.name());
        device.ifPresent(id -> key.append(":phone-").append(id));
        lane.ifPresent(index -> key.append(":lane-").append(index));
        ticket.ifPresent(number -> key.append(":ticket-").append(number));
        return key.toString();
    }
}
