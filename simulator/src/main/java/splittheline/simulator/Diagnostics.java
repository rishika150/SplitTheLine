package splittheline.simulator;

/** Receives the causes of failures for a log. None of this reaches a trace, a view or a client. */
@FunctionalInterface
public interface Diagnostics {
    /**
     * @param scanner name of the scanner concerned, or null
     * @param failure what kind of failure it was
     */
    void failed(String runId, String scanner, String failure, Exception cause);
}
