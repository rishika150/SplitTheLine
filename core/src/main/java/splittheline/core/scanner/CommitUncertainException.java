package splittheline.core.scanner;

/** A commit was attempted and failed in a way that does not say whether it took effect. */
public final class CommitUncertainException extends StoreException {
    private static final long serialVersionUID = 1L;

    public CommitUncertainException(String message, Throwable cause) {
        super(message, cause);
    }
}
