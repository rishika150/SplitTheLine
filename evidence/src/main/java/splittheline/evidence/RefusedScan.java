package splittheline.evidence;

import java.util.Optional;
import splittheline.core.scanner.Decision;
import splittheline.core.scanner.Outcome;

/**
 * A ticket that a phone did not let in. A phone keeps these beside its journal and not in it, so there
 * is no chain that would show that one is missing. They help to understand an event. They never decide
 * whether it adds up.
 *
 * @param number counts the refusals of one phone, from 1
 * @param afterSequence the last journal entry at that time, which is the only order there is
 * @param ticket only for a genuine ticket of this event
 */
public record RefusedScan(long number, long afterSequence, Reason reason, Optional<Long> ticket) {

    public RefusedScan {
        if (number < 1 || afterSequence < 0
                || ticket.isPresent() && (ticket.get() < 1 || ticket.get() > 0xFFFF_FFFFL)) {
            throw new IllegalArgumentException("not a refused scan");
        }
    }

    /** The codes are part of the format and never change. */
    public enum Reason {
        ALREADY_ADMITTED(1),
        INVALID_TICKET(2),
        WRONG_EVENT(3),
        WRONG_GROUP(4),
        TRANSFER_PENDING(5),
        AUTHORITY_TRANSFERRED(6),
        EVENT_NOT_OPEN(7),
        EVENT_CLOSED(8),
        STORAGE_FAILURE(9),
        OUTCOME_UNCERTAIN(10);

        private final int code;

        Reason(int code) {
            this.code = code;
        }

        int code() {
            return code;
        }

        static Reason of(int code) throws EvidenceException {
            for (Reason reason : values()) {
                if (reason.code == code) {
                    return reason;
                }
            }
            throw new EvidenceException(
                    EvidenceException.Problem.MALFORMED, "no such reason: " + code);
        }
    }

    /** Empty if the ticket was let in. */
    public static Optional<Reason> reasonOf(Decision decision) {
        if (decision.outcome() == Outcome.ADMITTED) {
            return Optional.empty();
        }
        return Optional.of(Reason.valueOf(decision.outcome().name()));
    }
}
