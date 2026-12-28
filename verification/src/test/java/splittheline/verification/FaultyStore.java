package splittheline.verification;

import splittheline.core.scanner.CommitUncertainException;
import splittheline.core.scanner.ScannerStore;
import splittheline.core.scanner.StoreException;

/** Passes everything to a real store, and makes chosen write transactions fail in chosen ways. */
public final class FaultyStore implements ScannerStore {
    public enum Fault {
        /** The work is done and then rolled back. */
        LOST,
        /** The commit takes effect, but the caller is not told. */
        COMMITTED_UNKNOWN,
        /** The commit does not take effect, and the caller is not told that either. */
        LOST_UNKNOWN
    }

    private final ScannerStore store;
    private Fault next;
    private boolean unreadable;

    public FaultyStore(ScannerStore store) {
        this.store = store;
    }

    /** Applies to the next write transaction only. */
    public void failNextWrite(Fault fault) {
        next = fault;
    }

    public void setUnreadable(boolean unreadable) {
        this.unreadable = unreadable;
    }

    @Override
    public <T> T write(Work<T> work) throws StoreException {
        Fault fault = next;
        next = null;
        if (fault == null) {
            return store.write(work);
        }
        if (fault == Fault.COMMITTED_UNKNOWN) {
            store.write(work);
        } else {
            rollBack(work);
        }
        throw fault == Fault.LOST
                ? new StoreException("injected")
                : new CommitUncertainException("injected", null);
    }

    private <T> void rollBack(Work<T> work) throws StoreException {
        try {
            store.write(transaction -> {
                work.run(transaction);
                throw new Abandoned();
            });
        } catch (Abandoned expected) {
            // The real store has rolled the work back.
        }
    }

    @Override
    public <T> T read(Work<T> work) throws StoreException {
        if (unreadable) {
            throw new StoreException("injected");
        }
        return store.read(work);
    }

    private static final class Abandoned extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }
}
