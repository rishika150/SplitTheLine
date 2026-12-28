package splittheline.core.scanner;

import java.util.List;
import java.util.Optional;
import splittheline.core.JournalEntry;
import splittheline.core.TransferRequest;

/** Everything a store holds, read in one transaction. */
record Records(
        Optional<Enrollment> enrollment,
        List<Holding> holdings,
        List<Long> admissions,
        List<TransferRequest> requests,
        List<OutgoingTransfer> outgoing,
        List<IncomingTransfer> incoming,
        List<JournalEntry> journal) {

    static Records load(StoreTransaction tx) throws StoreException {
        return new Records(tx.enrollment(), tx.holdings(), tx.admissions(), tx.requests(),
                tx.outgoing(), tx.incoming(), tx.entriesAfter(0));
    }
}
