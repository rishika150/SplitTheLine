package splittheline.simulator;

import java.util.Set;

/**
 * One thing that happened in a simulation, as its observer saw it. This is not any scanner's journal.
 * A refused scan, for example, is here and nowhere else.
 *
 * @param other the other scanner concerned
 * @param outcome what the engine answered, or null if no engine was involved
 * @param reason more about the outcome, or about what the simulated world did
 * @param causedBy sequence of the event that led to this one, or null
 * @param before what the scanner's record of the group said before, and {@code after} afterwards
 * @param journalSequence the scanner's own durable entry for this, or null if it kept none
 * @param seenBy the scanners, and possibly {@link #SERVER}, that could notice this themselves
 */
record TraceEvent(
        int sequence, int step, Kind kind, String scanner, String group, Long ticket,
        String message, String other, String outcome, String reason, Integer causedBy,
        String before, String after, Long journalSequence, Set<String> seenBy) {

    static final String SERVER = "SERVER";

    enum Kind {
        SCANNER_ENROLLED,
        EVENT_OPENED,
        SCAN_ADMITTED,
        SCAN_REJECTED,
        /** Neither admitted nor rejected. Storage failed or the outcome is uncertain. */
        SCAN_FAILED,
        TRANSFER_REQUESTED,
        REQUEST_SHOWN_AGAIN,
        REQUEST_REFUSED,
        REQUEST_READ,
        GRANT_COMMITTED,
        GRANT_SHOWN_AGAIN,
        TRANSFER_REFUSED,
        /** Somebody shows a record that is not genuine. The next event is the scanner's answer. */
        FORGERY_SHOWN,
        MESSAGE_PRESENTED,
        MESSAGE_READ,
        MESSAGE_DROPPED,
        MESSAGE_DELAYED,
        MESSAGE_NOT_SHOWN,
        GRANT_IMPORTED,
        GRANT_REPEATED,
        GRANT_REFUSED,
        RECEIPT_CREATED,
        RECEIPT_RECEIVED,
        RECEIPT_REPEATED,
        RECEIPT_REFUSED,
        CONNECTION_LOST,
        CONNECTION_RESTORED,
        SCANNER_RESTARTED,
        SCANNER_REFUSED_TO_START,
        SCANNER_UNAVAILABLE,
        SCANNER_RESTORED,
        SCANNER_LOST,
        SCANNER_CLOSED,
        CLOSE_REFUSED,
        EVIDENCE_UPLOADED,
        EVIDENCE_REJECTED
    }

    TraceEvent {
        seenBy = Set.copyOf(seenBy);
    }

    boolean isSeenBy(String viewer) {
        return seenBy.contains(viewer);
    }
}
