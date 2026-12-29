package splittheline.verification.model;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Optional;
import splittheline.core.JournalEntry;
import splittheline.core.UsedBitmap;
import splittheline.core.scanner.Holding;
import splittheline.core.scanner.IncomingTransfer;
import splittheline.core.scanner.OutgoingTransfer;
import splittheline.core.scanner.ScannerStore;
import splittheline.core.scanner.StoreException;
import splittheline.core.scanner.StoreTransaction;

/**
 * Three tempting designs that are wrong. They exist only here, to show that the checks notice them.
 * Each also has to work around the database, which would otherwise refuse to go along.
 */
public final class UnsafeStore implements ScannerStore {
    public enum Design {
        /** Takes a group back if no receipt has arrived. */
        RESTORE_WITHOUT_RECEIPT,
        /** Starts a received group with no used tickets. */
        FORGET_USED_TICKETS,
        /** Installs a grant again whenever it is shown again. */
        REAPPLY_GRANTS
    }

    private final ScannerStore store;
    private final Design design;

    public UnsafeStore(ScannerStore store, Design design) {
        this.store = store;
        this.design = design;
    }

    @Override
    public <T> T write(Work<T> work) throws StoreException {
        return store.write(tx -> work.run(unsafe(tx)));
    }

    @Override
    public <T> T read(Work<T> work) throws StoreException {
        return store.read(tx -> work.run(unsafe(tx)));
    }

    private StoreTransaction unsafe(StoreTransaction tx) {
        return (StoreTransaction) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {StoreTransaction.class}, (self, method, arguments) ->
                        switch (design) {
                            case RESTORE_WITHOUT_RECEIPT -> restoring(tx, method, arguments);
                            case FORGET_USED_TICKETS -> forgetting(tx, method, arguments);
                            case REAPPLY_GRANTS -> reapplying(tx, method, arguments);
                        });
    }

    private static Object restoring(StoreTransaction tx, Method method, Object[] arguments)
            throws Throwable {
        if (method.getName().equals("holding")) {
            long group = (long) arguments[0];
            Optional<Holding> holding = tx.holding(group);
            boolean unconfirmed = tx.outgoing(group).flatMap(OutgoingTransfer::receipt).isEmpty();
            return holding.map(h -> unconfirmed ? new Holding(group, true, h.used(), h.version()) : h);
        }
        if (method.getName().equals("updateHolding")) {
            Holding expected = (Holding) arguments[0];
            if (!tx.holding(expected.group()).orElseThrow().live()) {
                return null;
            }
        }
        return call(tx, method, arguments);
    }

    private static Object forgetting(StoreTransaction tx, Method method, Object[] arguments)
            throws Throwable {
        if (method.getName().equals("insertHolding")) {
            tx.insertHolding(new Holding(
                    ((Holding) arguments[0]).group(), true, UsedBitmap.empty(), 1));
            return null;
        }
        return call(tx, method, arguments);
    }

    private static Object reapplying(StoreTransaction tx, Method method, Object[] arguments)
            throws Throwable {
        switch (method.getName()) {
            case "incoming":
                return arguments == null ? tx.incoming() : Optional.empty();
            case "insertHolding":
                Holding received = (Holding) arguments[0];
                Optional<Holding> current = tx.holding(received.group());
                if (current.isPresent()) {
                    tx.updateHolding(current.get(), new Holding(received.group(), true,
                            received.used(), current.get().version() + 1));
                    return null;
                }
                break;
            case "insertIncoming":
                if (tx.incoming(((IncomingTransfer) arguments[0]).chain().last().group())
                        .isPresent()) {
                    return null;
                }
                break;
            case "append":
                JournalEntry entry = (JournalEntry) arguments[0];
                if (tx.hasEntry(entry.kind(), entry.operationId().toByteArray())) {
                    return null;
                }
                break;
            default:
        }
        return call(tx, method, arguments);
    }

    private static Object call(StoreTransaction tx, Method method, Object[] arguments)
            throws Throwable {
        try {
            return method.invoke(tx, arguments);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
