package splittheline.core.scanner;

/**
 * Receives the cause of a failure that a {@link Decision} only names. It is meant for a log that
 * operators read and never for a screen. It is called before the answer is given, so it should be
 * quick and must not throw.
 */
@FunctionalInterface
public interface FailureLog {
    /**
     * @param failure {@link Outcome#STORAGE_FAILURE}, {@link Outcome#SIGNING_FAILED} or {@link
     *     Outcome#OUTCOME_UNCERTAIN}. An uncertain commit is reported even if the device could then
     *     settle it, and answered with something better.
     */
    void record(Outcome failure, Exception cause);
}
