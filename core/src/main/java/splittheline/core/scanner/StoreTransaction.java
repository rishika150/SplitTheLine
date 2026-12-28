package splittheline.core.scanner;

import java.util.List;
import java.util.Optional;
import splittheline.core.FinalHead;
import splittheline.core.GrantChain;
import splittheline.core.JournalEntry;
import splittheline.core.Receipt;
import splittheline.core.TransferRequest;

/**
 * Reads and writes inside one transaction. Every insert must fail if its key is already present, and
 * every update must fail unless the stored row is exactly the expected one.
 */
public interface StoreTransaction {
    /** Empty before enrollment. There is at most one, and its manifest and device never change. */
    Optional<Enrollment> enrollment() throws StoreException;

    /** The phase alone, without decoding the manifest. Fails before enrollment. */
    Phase phase() throws StoreException;

    void insertEnrollment(Enrollment enrollment) throws StoreException;

    void open() throws StoreException;

    void close(FinalHead finalHead) throws StoreException;

    Optional<Holding> holding(long group) throws StoreException;

    List<Holding> holdings() throws StoreException;

    void insertHolding(Holding holding) throws StoreException;

    void updateHolding(Holding expected, Holding next) throws StoreException;

    /** Ticket numbers admitted here, in the order of their journal entries. */
    List<Long> admissions() throws StoreException;

    boolean isAdmitted(long ticket) throws StoreException;

    /** Unique by ticket. */
    void insertAdmission(long ticket, long journalSequence) throws StoreException;

    Optional<TransferRequest> request(long group, int source) throws StoreException;

    List<TransferRequest> requests() throws StoreException;

    /** Unique by group and source. */
    void insertRequest(TransferRequest request) throws StoreException;

    Optional<OutgoingTransfer> outgoing(long group) throws StoreException;

    List<OutgoingTransfer> outgoing() throws StoreException;

    /** Unique by group. */
    void insertOutgoing(GrantChain chain) throws StoreException;

    /** Fails if a receipt is already stored. */
    void acknowledge(long group, Receipt receipt) throws StoreException;

    Optional<IncomingTransfer> incoming(long group) throws StoreException;

    List<IncomingTransfer> incoming() throws StoreException;

    /** Unique by group. */
    void insertIncoming(IncomingTransfer transfer) throws StoreException;

    Optional<JournalEntry> lastEntry() throws StoreException;

    List<JournalEntry> entriesAfter(long sequence) throws StoreException;

    /** Unique by sequence, and by kind and operation ID. Entries never change. */
    void append(JournalEntry entry) throws StoreException;

    boolean hasEntry(JournalEntry.Kind kind, byte[] operationId) throws StoreException;
}
