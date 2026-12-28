package splittheline.verification;

import splittheline.core.scanner.ScannerStore;
import splittheline.core.scanner.StoreException;

/** Runs something after all of a transaction's writes and before its commit. */
final class PausingStore implements ScannerStore {
    private final ScannerStore store;
    private final Runnable beforeCommit;

    PausingStore(ScannerStore store, Runnable beforeCommit) {
        this.store = store;
        this.beforeCommit = beforeCommit;
    }

    @Override
    public <T> T write(Work<T> work) throws StoreException {
        return store.write(transaction -> {
            T result = work.run(transaction);
            beforeCommit.run();
            return result;
        });
    }

    @Override
    public <T> T read(Work<T> work) throws StoreException {
        return store.read(work);
    }
}
