package splittheline.simulator.view;

/**
 * One event as a scanner or the server noticed it. It has no message ID and no step of the run, because
 * gaps in either would show that something had happened somewhere else.
 *
 * @param sequence position in this perspective's own list, from 1
 * @param other the other scanner concerned
 * @param outcome what the scanner's engine answered
 * @param causedBy sequence of the event that led to this one, if this perspective saw that too
 * @param before the scanner's own record of the group before, and {@code after} afterwards
 * @param journalSequence the scanner's durable entry for this. Null if it kept none.
 */
public record LocalEntry(
        int sequence, String kind, String scanner, String group, Long ticket, String other,
        String outcome, String reason, Integer causedBy, String before, String after,
        Long journalSequence) {}
