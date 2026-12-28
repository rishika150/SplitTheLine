package splittheline.simulator.view;

/**
 * One event as the observer sees it.
 *
 * @param sequence position among all events, from 1
 * @param message ID of the message concerned
 * @param other the other scanner concerned
 * @param outcome what the scanner's engine answered
 * @param causedBy sequence of the event that led to this one
 * @param before the scanner's own record of the group before, and {@code after} afterwards
 * @param journalSequence the scanner's durable entry for this. Null if it kept none.
 */
public record TraceEntry(
        int sequence, int step, String kind, String scanner, String group, Long ticket,
        String message, String other, String outcome, String reason, Integer causedBy,
        String before, String after, Long journalSequence) {}
