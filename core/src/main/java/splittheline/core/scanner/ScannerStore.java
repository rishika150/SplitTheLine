package splittheline.core.scanner;

/**
 * The durable records of one device for one event. Implementations belong to a platform.
 *
 * <p>The safety of a handover rests on this contract:
 *
 * <ul>
 *   <li>Write transactions on the same records run one at a time, even from separate connections or
 *       processes. Each sees everything committed before it began.
 *   <li>{@link #write} returns only after a durable commit. If the work throws, nothing is stored.
 *   <li>A failure that leaves the outcome of a commit in doubt is reported as a {@link
 *       CommitUncertainException}, and as nothing else.
 * </ul>
 *
 * <p>The engine answers only that storage failed, and passes the exception to its {@link FailureLog}.
 * It should say what went wrong without quoting stored records.
 */
public interface ScannerStore {
    interface Work<T> {
        T run(StoreTransaction transaction) throws StoreException;
    }

    <T> T write(Work<T> work) throws StoreException;

    /** Runs against one consistent committed state. The work must not write. */
    <T> T read(Work<T> work) throws StoreException;
}
