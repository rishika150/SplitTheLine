package splittheline.sqlite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static splittheline.core.Venue.A;
import static splittheline.core.Venue.E;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import splittheline.core.EventManifest;
import splittheline.core.Grant;
import splittheline.core.GrantChain;
import splittheline.core.JournalEntry;
import splittheline.core.JournalEntry.Kind;
import splittheline.core.Receipt;
import splittheline.core.SignedGrant;
import splittheline.core.SignedManifest;
import splittheline.core.TransferRequest;
import splittheline.core.UsedBitmap;
import splittheline.core.Venue;
import splittheline.core.scanner.CommitUncertainException;
import splittheline.core.scanner.Enrollment;
import splittheline.core.scanner.Holding;
import splittheline.core.scanner.IncomingTransfer;
import splittheline.core.scanner.Phase;
import splittheline.core.scanner.ScannerStore.Work;
import splittheline.core.scanner.StoreException;

/** What the engine relies on from its storage, checked against real files. */
class SqliteScannerStoreTest {
    private static final Holding HOLDING = new Holding(1, true, UsedBitmap.empty(), 1);

    @TempDir Path directory;

    private final Venue venue = Venue.northLawn();
    private final EventManifest manifest = venue.manifest();
    private Path file;

    @BeforeEach
    void chooseFile() {
        file = directory.resolve("scanner.db");
    }

    @Test
    void everyConnectionIsWalWithFullSync() throws Exception {
        for (int connection = 0; connection < 3; connection++) {
            try (SqliteScannerStore store = SqliteScannerStore.open(file)) {
                assertEquals("wal", store.pragma("journal_mode"));
                assertEquals("2", store.pragma("synchronous"));
                assertEquals("1", store.pragma("foreign_keys"));
            }
        }
    }

    @Test
    void recordsComeBackAsTheyWereStored() throws Exception {
        JournalEntry entry = entry();
        TransferRequest request = request();
        GrantChain chain = chain(request);
        Receipt receipt = Receipt.create(chain.last(), Venue.signer(E));
        try (SqliteScannerStore store = SqliteScannerStore.open(file)) {
            store.write(changing(tx -> {
                tx.append(entry);
                tx.insertEnrollment(new Enrollment(signedManifest(), A, Phase.READY, Optional.empty()));
                tx.insertHolding(HOLDING);
                tx.updateHolding(HOLDING, new Holding(1, true, UsedBitmap.empty().with(19), 2));
                tx.insertAdmission(145, 1);
                tx.insertRequest(request);
                tx.insertOutgoing(chain);
                tx.acknowledge(1, receipt);
                tx.insertIncoming(new IncomingTransfer(chain, receipt));
                tx.open();
            }));
        }
        try (SqliteScannerStore store = SqliteScannerStore.open(file)) {
            store.read(changing(tx -> {
                assertEquals(Phase.OPEN, tx.phase());
                assertEquals(A, tx.enrollment().orElseThrow().device());
                assertEquals(List.of(entry), tx.entriesAfter(0));
                assertEquals(List.of(), tx.entriesAfter(1));
                assertEquals(entry, tx.lastEntry().orElseThrow());
                assertTrue(tx.hasEntry(Kind.ENROLLED, manifest.digest()));
                assertFalse(tx.hasEntry(Kind.CLOSED, manifest.digest()));
                assertEquals(List.of(new Holding(1, true, UsedBitmap.empty().with(19), 2)),
                        tx.holdings());
                assertEquals(List.of(145L), tx.admissions());
                assertTrue(tx.isAdmitted(145) && !tx.isAdmitted(146));
                assertSame(request.encoded(), tx.request(1, A).orElseThrow().encoded());
                assertTrue(tx.request(1, E).isEmpty() && tx.request(2, A).isEmpty());
                assertSame(chain.encoded(), tx.outgoing(1).orElseThrow().chain().encoded());
                assertSame(receipt.encoded(),
                        tx.outgoing(1).orElseThrow().receipt().orElseThrow().encoded());
                assertSame(receipt.encoded(), tx.incoming(1).orElseThrow().receipt().encoded());
                assertTrue(tx.incoming(2).isEmpty());
            }));
        }
    }

    @Test
    void eachRecordIsStoredOnce() throws Exception {
        TransferRequest request = request();
        TransferRequest otherNonce = TransferRequest.create(
                manifest, 1, A, E, new byte[] {1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0},
                Venue.signer(E));
        GrantChain chain = chain(request);
        Receipt receipt = Receipt.create(chain.last(), Venue.signer(E));
        Enrollment enrollment = new Enrollment(signedManifest(), A, Phase.READY, Optional.empty());
        try (SqliteScannerStore store = SqliteScannerStore.open(file)) {
            onlyOnce(store, tx -> tx.append(entry()));
            onlyOnce(store, tx -> tx.insertEnrollment(enrollment));
            onlyOnce(store, tx -> tx.insertHolding(HOLDING));
            onlyOnce(store, tx -> tx.insertAdmission(145, 1));
            onlyOnce(store, tx -> tx.insertRequest(request));
            refused(store, tx -> tx.insertRequest(otherNonce));
            onlyOnce(store, tx -> tx.insertOutgoing(chain));
            onlyOnce(store, tx -> tx.acknowledge(1, receipt));
            onlyOnce(store, tx -> tx.insertIncoming(new IncomingTransfer(chain, receipt)));
            onlyOnce(store, tx -> tx.open());
            // The same operation cannot be journaled under a new sequence number either.
            refused(store, tx -> tx.append(JournalEntry.after(
                    entry(), manifest, A, Kind.ENROLLED, manifest.digest(), new byte[0])));
        }
    }

    @Test
    void anUpdateBasedOnOldStateIsRefused() throws Exception {
        Holding next = new Holding(1, true, UsedBitmap.empty().with(0), 2);
        try (SqliteScannerStore store = SqliteScannerStore.open(file)) {
            store.write(changing(tx -> tx.insertHolding(HOLDING)));
            store.write(changing(tx -> tx.updateHolding(HOLDING, next)));

            refused(store, tx -> tx.updateHolding(HOLDING, next));
            refused(store, tx -> tx.updateHolding(
                    new Holding(1, false, next.used(), 2), new Holding(1, true, next.used(), 3)));

            assertEquals(next, store.read(tx -> tx.holding(1)).orElseThrow());
        }
    }

    /** Even a program that bypasses the engine cannot undo these. */
    @Test
    void theDatabaseItselfRefusesToGoBack() throws Exception {
        try (SqliteScannerStore store = SqliteScannerStore.open(file)) {
            store.write(changing(tx -> {
                tx.append(entry());
                tx.insertHolding(new Holding(1, false, UsedBitmap.empty().with(19), 2));
                tx.insertAdmission(145, 1);
                tx.insertOutgoing(chain(request()));
            }));
        }
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file);
                Statement sql = connection.createStatement()) {
            for (String command : List.of(
                    "UPDATE holding SET live = 1",
                    "UPDATE holding SET used = zeroblob(16)",
                    "DELETE FROM holding",
                    "UPDATE journal SET body = x'00'",
                    "DELETE FROM journal",
                    "UPDATE admission SET ticket = 146",
                    "DELETE FROM admission",
                    "UPDATE outgoing_grant SET envelope = x'00'",
                    "DELETE FROM outgoing_grant")) {
                assertThrows(SQLException.class, () -> sql.executeUpdate(command), command);
            }
        }
    }

    @Test
    void workThatFailsLeavesNothingBehind() throws Exception {
        try (SqliteScannerStore store = SqliteScannerStore.open(file)) {
            assertThrows(StoreException.class, () -> store.write(tx -> {
                tx.insertHolding(HOLDING);
                throw new StoreException("injected");
            }));
            assertThrows(IllegalStateException.class, () -> store.write(tx -> {
                tx.insertHolding(HOLDING);
                throw new IllegalStateException("injected");
            }));
            assertEquals(List.of(), store.read(tx -> tx.holdings()));
            store.write(changing(tx -> tx.insertHolding(HOLDING)));
        }
    }

    /** SQLite says why a commit failed, but not always whether it counted. */
    @Test
    void aFailedCommitIsOnlyCalledLostWhenItCertainlyWas() throws Exception {
        SqliteScannerStore.open(file).close();
        StoreException refused = failedCommit("nothing", HOLDING);
        assertFalse(refused instanceof CommitUncertainException);
        assertEquals(List.of(), holdings());

        assertTrue(failedCommit("ROLLBACK", HOLDING) instanceof CommitUncertainException);
        assertEquals(List.of(), holdings());

        assertTrue(failedCommit("COMMIT", HOLDING) instanceof CommitUncertainException);
        assertEquals(List.of(HOLDING), holdings());
    }

    /** Runs the given command where the store asked for COMMIT, then reports a failure. */
    private StoreException failedCommit(String instead, Holding holding) throws Exception {
        try (Connection real = DriverManager.getConnection("jdbc:sqlite:" + file)) {
            Connection failing = replacing(Connection.class, real, "createStatement",
                    arguments -> replacing(Statement.class, real.createStatement(), "execute",
                            command -> {
                                if (!"COMMIT".equals(command[0])) {
                                    return execute(real, (String) command[0]);
                                }
                                if (!instead.equals("nothing")) {
                                    execute(real, instead);
                                }
                                throw new SQLException("injected");
                            }));
            SqliteScannerStore store = new SqliteScannerStore(failing);
            return assertThrows(StoreException.class,
                    () -> store.write(changing(tx -> tx.insertHolding(holding))));
        }
    }

    private static boolean execute(Connection connection, String command) throws SQLException {
        try (Statement sql = connection.createStatement()) {
            return sql.execute(command);
        }
    }

    private interface Replacement {
        Object call(Object[] arguments) throws SQLException;
    }

    /** The same object with one method replaced. */
    private static <T> T replacing(
            Class<T> type, T target, String name, Replacement replacement) {
        return type.cast(Proxy.newProxyInstance(
                SqliteScannerStoreTest.class.getClassLoader(), new Class<?>[] {type},
                (self, method, arguments) -> {
                    if (method.getName().equals(name)) {
                        return replacement.call(arguments);
                    }
                    try {
                        return method.invoke(target, arguments);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                }));
    }

    private List<Holding> holdings() throws Exception {
        try (SqliteScannerStore store = SqliteScannerStore.open(file)) {
            return store.read(tx -> tx.holdings());
        }
    }

    @Test
    void aFullDiskStoresNothing() throws Exception {
        SqliteScannerStore.open(file).close();
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file);
                Statement sql = connection.createStatement()) {
            // Not a page more than the file already has.
            sql.execute("PRAGMA max_page_count = 1");
            SqliteScannerStore store = new SqliteScannerStore(connection);
            byte[] large = new byte[100_000];

            StoreException failure = assertThrows(StoreException.class,
                    () -> store.write(changing(tx -> {
                        tx.insertHolding(HOLDING);
                        tx.append(JournalEntry.after(
                                null, manifest, A, Kind.ENROLLED, manifest.digest(), large));
                    })));

            assertTrue(failure.getCause().getMessage().contains("SQLITE_FULL"),
                    failure.getCause().getMessage());
            assertFalse(failure instanceof CommitUncertainException);
            assertEquals(List.of(), store.read(tx -> tx.holdings()));
        }
    }

    @Test
    void aSecondWriterWaitsAndThenGivesUp() throws Exception {
        try (SqliteScannerStore first = SqliteScannerStore.open(file);
                Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file);
                Statement sql = connection.createStatement()) {
            sql.execute("PRAGMA busy_timeout = 50");
            SqliteScannerStore second = new SqliteScannerStore(connection);
            first.write(changing(tx -> {
                tx.insertHolding(HOLDING);
                StoreException busy = assertThrows(StoreException.class,
                        () -> second.write(other -> other.holdings()));
                assertTrue(busy.getCause().getMessage().contains("SQLITE_BUSY"));
                // Reading is still possible, and does not see the open transaction.
                assertEquals(List.of(), second.read(other -> other.holdings()));
            }));
            assertEquals(List.of(HOLDING), second.write(tx -> tx.holdings()));
        }
    }

    @Test
    void otherDatabasesAreRefusedAndLeftAlone() throws Exception {
        execute("CREATE TABLE something (id INTEGER)");
        assertThrows(StoreException.class, () -> SqliteScannerStore.open(file));
        assertEquals("1", single("SELECT count(*) FROM sqlite_schema"));

        file = directory.resolve("later.db");
        SqliteScannerStore.open(file).close();
        execute("PRAGMA user_version = 2");
        assertThrows(StoreException.class, () -> SqliteScannerStore.open(file));

        file = directory.resolve("garbage.db");
        Files.writeString(file, "not a database, but long enough to look at".repeat(100));
        assertThrows(StoreException.class, () -> SqliteScannerStore.open(file));
    }

    private void execute(String command) throws SQLException {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file)) {
            execute(connection, command);
        }
    }

    private String single(String query) throws SQLException {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file);
                Statement sql = connection.createStatement();
                ResultSet row = sql.executeQuery(query)) {
            return row.getString(1);
        }
    }

    private interface Change {
        void run(splittheline.core.scanner.StoreTransaction tx) throws StoreException;
    }

    private static Work<Boolean> changing(Change change) {
        return tx -> {
            change.run(tx);
            return true;
        };
    }

    private static void onlyOnce(SqliteScannerStore store, Change change) throws StoreException {
        store.write(changing(change));
        refused(store, change);
    }

    private static void refused(SqliteScannerStore store, Change change) {
        assertThrows(StoreException.class, () -> store.write(changing(change)));
    }

    private static void assertSame(byte[] expected, byte[] actual) {
        org.junit.jupiter.api.Assertions.assertArrayEquals(expected, actual);
    }

    private JournalEntry entry() {
        return JournalEntry.after(
                null, manifest, A, Kind.ENROLLED, manifest.digest(), new byte[0]);
    }

    private SignedManifest signedManifest() {
        try {
            return SignedManifest.sign(manifest, Venue.issuer());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private TransferRequest request() {
        try {
            return TransferRequest.create(manifest, 1, A, E, new byte[16], Venue.signer(E));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private GrantChain chain(TransferRequest request) {
        try {
            return GrantChain.of(SignedGrant.sign(Grant.create(manifest.digest(), 1, 1, A, E,
                    request.nonce(), new byte[32], new byte[16]), Venue.signer(A)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
