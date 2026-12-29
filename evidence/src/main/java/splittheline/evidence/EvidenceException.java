package splittheline.evidence;

/** A batch, a file or a proof cannot be used. Nothing in it may be believed. */
public final class EvidenceException extends Exception {
    private static final long serialVersionUID = 1L;

    public enum Problem {
        /** It is no evidence at all, or incomplete, or written by a newer version. */
        MALFORMED,
        WRONG_EVENT,
        UNKNOWN_DEVICE,
        /** Changed on the way, or signed by somebody else. */
        BAD_SIGNATURE
    }

    private final Problem problem;

    EvidenceException(Problem problem, String message) {
        super(problem + ": " + message);
        this.problem = problem;
    }

    EvidenceException(Problem problem, String message, Throwable cause) {
        super(problem + ": " + message, cause);
        this.problem = problem;
    }

    public Problem problem() {
        return problem;
    }
}
