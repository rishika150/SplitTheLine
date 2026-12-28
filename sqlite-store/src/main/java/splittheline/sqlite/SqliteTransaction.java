package splittheline.sqlite;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import splittheline.core.Bytes;
import splittheline.core.FinalHead;
import splittheline.core.GrantChain;
import splittheline.core.JournalEntry;
import splittheline.core.ProtocolException;
import splittheline.core.Receipt;
import splittheline.core.SignedManifest;
import splittheline.core.TransferRequest;
import splittheline.core.UsedBitmap;
import splittheline.core.scanner.Enrollment;
import splittheline.core.scanner.Holding;
import splittheline.core.scanner.IncomingTransfer;
import splittheline.core.scanner.OutgoingTransfer;
import splittheline.core.scanner.Phase;
import splittheline.core.scanner.StoreException;
import splittheline.core.scanner.StoreTransaction;

/** Maps the engine's records to rows. Every write has to change exactly one row. */
final class SqliteTransaction implements StoreTransaction {
    private static final String HOLDING = "SELECT ticket_group, live, used, version FROM holding";
    private static final String REQUEST = "SELECT envelope FROM request";
    private static final String OUTGOING = "SELECT envelope, receipt FROM outgoing_grant";
    private static final String INCOMING = "SELECT envelope, receipt FROM incoming_grant";
    private static final String JOURNAL =
            "SELECT sequence, previous_digest, kind, operation_id, body, digest FROM journal";

    private final Connection connection;

    SqliteTransaction(Connection connection) {
        this.connection = connection;
    }

    @Override
    public Optional<Enrollment> enrollment() throws StoreException {
        return first(select("SELECT manifest, device, phase, final_head FROM enrollment",
                row -> new Enrollment(
                        SignedManifest.decode(row.getBytes(1)),
                        row.getInt(2),
                        Phase.valueOf(row.getString(3)),
                        row.getBytes(4) == null
                                ? Optional.empty()
                                : Optional.of(FinalHead.decode(row.getBytes(4))))));
    }

    @Override
    public Phase phase() throws StoreException {
        return first(select("SELECT phase FROM enrollment", row -> Phase.valueOf(row.getString(1))))
                .orElseThrow(() -> new StoreException("there is no enrollment"));
    }

    @Override
    public void insertEnrollment(Enrollment enrollment) throws StoreException {
        change("INSERT INTO enrollment (id, device, manifest, phase) VALUES (1, ?, ?, ?)",
                enrollment.device(), enrollment.manifest().encoded(), enrollment.phase().name());
    }

    @Override
    public void open() throws StoreException {
        change("UPDATE enrollment SET phase = 'OPEN' WHERE phase = 'READY'");
    }

    @Override
    public void close(FinalHead finalHead) throws StoreException {
        change("UPDATE enrollment SET phase = 'CLOSED', final_head = ? WHERE phase != 'CLOSED'",
                finalHead.encoded());
    }

    @Override
    public Optional<Holding> holding(long group) throws StoreException {
        return first(select(HOLDING + " WHERE ticket_group = ?", SqliteTransaction::holding,
                group));
    }

    @Override
    public List<Holding> holdings() throws StoreException {
        return select(HOLDING + " ORDER BY ticket_group", SqliteTransaction::holding);
    }

    @Override
    public void insertHolding(Holding holding) throws StoreException {
        change("INSERT INTO holding (ticket_group, live, used, version) VALUES (?, ?, ?, ?)",
                holding.group(), holding.live(), holding.used().toByteArray(), holding.version());
    }

    @Override
    public void updateHolding(Holding expected, Holding next) throws StoreException {
        change("UPDATE holding SET live = ?, used = ?, version = ?"
                        + " WHERE ticket_group = ? AND live = ? AND used = ? AND version = ?",
                next.live(), next.used().toByteArray(), next.version(),
                expected.group(), expected.live(), expected.used().toByteArray(),
                expected.version());
    }

    @Override
    public List<Long> admissions() throws StoreException {
        return select("SELECT ticket FROM admission ORDER BY sequence", row -> row.getLong(1));
    }

    @Override
    public boolean isAdmitted(long ticket) throws StoreException {
        return !select("SELECT 1 FROM admission WHERE ticket = ?", row -> true, ticket).isEmpty();
    }

    @Override
    public void insertAdmission(long ticket, long journalSequence) throws StoreException {
        change("INSERT INTO admission (ticket, sequence) VALUES (?, ?)", ticket, journalSequence);
    }

    @Override
    public Optional<TransferRequest> request(long group, int source) throws StoreException {
        return first(select(REQUEST + " WHERE ticket_group = ? AND source = ?",
                SqliteTransaction::request, group, source));
    }

    @Override
    public List<TransferRequest> requests() throws StoreException {
        return select(REQUEST + " ORDER BY ticket_group, source", SqliteTransaction::request);
    }

    @Override
    public void insertRequest(TransferRequest request) throws StoreException {
        change("INSERT INTO request (ticket_group, source, nonce, envelope) VALUES (?, ?, ?, ?)",
                request.group(), request.source(), request.nonce(), request.encoded());
    }

    @Override
    public Optional<OutgoingTransfer> outgoing(long group) throws StoreException {
        return first(select(OUTGOING + " WHERE ticket_group = ?", SqliteTransaction::outgoing,
                group));
    }

    @Override
    public List<OutgoingTransfer> outgoing() throws StoreException {
        return select(OUTGOING + " ORDER BY ticket_group", SqliteTransaction::outgoing);
    }

    @Override
    public void insertOutgoing(GrantChain chain) throws StoreException {
        change("INSERT INTO outgoing_grant (ticket_group, grant_id, envelope) VALUES (?, ?, ?)",
                chain.last().group(), chain.last().id(), chain.encoded());
    }

    @Override
    public void acknowledge(long group, Receipt receipt) throws StoreException {
        change("UPDATE outgoing_grant SET receipt = ?"
                        + " WHERE ticket_group = ? AND grant_id = ? AND receipt IS NULL",
                receipt.encoded(), group, receipt.grantId());
    }

    @Override
    public Optional<IncomingTransfer> incoming(long group) throws StoreException {
        return first(select(INCOMING + " WHERE ticket_group = ?", SqliteTransaction::incoming,
                group));
    }

    @Override
    public List<IncomingTransfer> incoming() throws StoreException {
        return select(INCOMING + " ORDER BY ticket_group", SqliteTransaction::incoming);
    }

    @Override
    public void insertIncoming(IncomingTransfer transfer) throws StoreException {
        change("INSERT INTO incoming_grant (ticket_group, grant_id, envelope, receipt)"
                        + " VALUES (?, ?, ?, ?)",
                transfer.chain().last().group(), transfer.chain().last().id(),
                transfer.chain().encoded(), transfer.receipt().encoded());
    }

    @Override
    public Optional<JournalEntry> lastEntry() throws StoreException {
        return first(select(JOURNAL + " ORDER BY sequence DESC LIMIT 1", SqliteTransaction::entry));
    }

    @Override
    public List<JournalEntry> entriesAfter(long sequence) throws StoreException {
        return select(JOURNAL + " WHERE sequence > ? ORDER BY sequence", SqliteTransaction::entry,
                sequence);
    }

    @Override
    public void append(JournalEntry entry) throws StoreException {
        change("INSERT INTO journal"
                        + " (sequence, previous_digest, kind, operation_id, body, digest)"
                        + " VALUES (?, ?, ?, ?, ?, ?)",
                entry.sequence(), entry.previousDigest().toByteArray(), entry.kind().code(),
                entry.operationId().toByteArray(), entry.body().toByteArray(),
                entry.digest().toByteArray());
    }

    @Override
    public boolean hasEntry(JournalEntry.Kind kind, byte[] operationId) throws StoreException {
        return !select("SELECT 1 FROM journal WHERE kind = ? AND operation_id = ?", row -> true,
                kind.code(), operationId).isEmpty();
    }

    private static Holding holding(ResultSet row) throws SQLException, ProtocolException {
        return new Holding(row.getLong(1), row.getBoolean(2), UsedBitmap.of(row.getBytes(3)),
                row.getLong(4));
    }

    private static TransferRequest request(ResultSet row) throws SQLException, ProtocolException {
        return TransferRequest.decode(row.getBytes(1));
    }

    private static OutgoingTransfer outgoing(ResultSet row)
            throws SQLException, ProtocolException {
        byte[] receipt = row.getBytes(2);
        return new OutgoingTransfer(GrantChain.decode(row.getBytes(1)),
                receipt == null ? Optional.empty() : Optional.of(Receipt.decode(receipt)));
    }

    private static IncomingTransfer incoming(ResultSet row)
            throws SQLException, ProtocolException {
        return new IncomingTransfer(
                GrantChain.decode(row.getBytes(1)), Receipt.decode(row.getBytes(2)));
    }

    private static JournalEntry entry(ResultSet row) throws SQLException {
        return new JournalEntry(row.getLong(1), Bytes.of(row.getBytes(2)),
                JournalEntry.Kind.of(row.getInt(3)), Bytes.of(row.getBytes(4)),
                Bytes.of(row.getBytes(5)), Bytes.of(row.getBytes(6)));
    }

    private interface Mapper<T> {
        T map(ResultSet row) throws SQLException, ProtocolException;
    }

    private <T> List<T> select(String query, Mapper<T> mapper, Object... parameters)
            throws StoreException {
        try (PreparedStatement sql = prepare(query, parameters);
                ResultSet row = sql.executeQuery()) {
            List<T> found = new ArrayList<>();
            while (row.next()) {
                found.add(mapper.map(row));
            }
            return found;
        } catch (SQLException e) {
            throw new StoreException("cannot read", e);
        } catch (ProtocolException | IllegalArgumentException e) {
            throw new StoreException("a stored record is damaged", e);
        }
    }

    private static <T> Optional<T> first(List<T> found) {
        return found.stream().findFirst();
    }

    private void change(String command, Object... parameters) throws StoreException {
        try (PreparedStatement sql = prepare(command, parameters)) {
            if (sql.executeUpdate() != 1) {
                throw new StoreException("the stored state is not what was expected");
            }
        } catch (SQLException e) {
            throw new StoreException("cannot write", e);
        }
    }

    private PreparedStatement prepare(String command, Object... parameters) throws SQLException {
        PreparedStatement sql = connection.prepareStatement(command);
        try {
            for (int i = 0; i < parameters.length; i++) {
                sql.setObject(i + 1, parameters[i]);
            }
            return sql;
        } catch (SQLException | RuntimeException e) {
            sql.close();
            throw e;
        }
    }
}
