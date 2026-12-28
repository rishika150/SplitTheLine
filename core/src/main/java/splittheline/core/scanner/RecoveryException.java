package splittheline.core.scanner;

/** The stored records cannot be relied on. Nothing was changed, so they remain as evidence. */
public final class RecoveryException extends Exception {
    private static final long serialVersionUID = 1L;

    public enum Problem {
        /** There is no enrollment. This may be a new store or an erased one. */
        NOT_ENROLLED,
        /** Storage failed, or a stored record cannot be decoded. */
        UNREADABLE,
        /** A stored signed message does not verify. */
        INVALID_RECORD,
        /** An entry was changed, removed from the middle or could not have happened. */
        BROKEN_JOURNAL,
        /** The current state is not what the journal leads to. */
        STATE_MISMATCH
    }

    private final Problem problem;

    RecoveryException(Problem problem, String message) {
        super(problem + ": " + message);
        this.problem = problem;
    }

    RecoveryException(Problem problem, String message, Throwable cause) {
        super(problem + ": " + message, cause);
        this.problem = problem;
    }

    public Problem problem() {
        return problem;
    }
}
