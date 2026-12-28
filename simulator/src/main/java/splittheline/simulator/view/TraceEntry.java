package splittheline.simulator.view;

/**
 * One event, as far as the chosen perspective could notice it.
 *
 * @param sequence position in this perspective's own list, from 1
 * @param message ID of the message concerned. Only the observer sees it.
 * @param other the other scanner concerned
 * @param outcome what the scanner's engine answered
 * @param causedBy sequence of the event that led to this one, if this perspective saw that too
 * @param before the scanner's own record of the group before, and {@code after} afterwards
 * @param journalSequence the scanner's durable entry for this. Null if it kept none.
 */
public record TraceEntry(
        int sequence, int step, String kind, String scanner, String group, Long ticket,
        String message, String other, String outcome, String reason, Integer causedBy,
        String before, String after, Long journalSequence) {}
