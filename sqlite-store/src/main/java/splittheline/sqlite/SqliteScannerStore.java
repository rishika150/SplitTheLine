package splittheline.sqlite;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import splittheline.core.scanner.CommitUncertainException;
import splittheline.core.scanner.ScannerStore;
import splittheline.core.scanner.StoreException;

/**
 * One device's records in one SQLite file, over one connection.
 *
 * <p>Several stores may be open on the same file. {@code BEGIN IMMEDIATE} takes SQLite's writer lock
 * before anything is read, and that is what makes their write transactions run one at a time. The
 * methods are synchronized only because a connection cannot run two transactions at once.
 */
public final class SqliteScannerStore implements ScannerStore, AutoCloseable {
    private static final int SCHEMA_VERSION = 1;
    private static final int BUSY_TIMEOUT_MILLIS = 5_000;
    private static final String SYNCHRONOUS_FULL = "2";

    private final Connection connection;
    private final SqliteTransaction transaction;

    SqliteScannerStore(Connection connection) {
        this.connection = connection;
        this.transaction = new SqliteTransaction(connection);
    }

    /**
     * Opens the file, creating empty tables if it is new. An empty store has no enrollment and
     * therefore no authority, so a lost file cannot come back to life by being opened.
     */
    public static SqliteScannerStore open(Path file) throws StoreException {
        try {
            Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file);
            try {
                configure(connection);
                createTablesIfNew(connection);
                return new SqliteScannerStore(connection);
            } catch (SQLException | StoreException | RuntimeException e) {
                connection.close();
                throw e;
            }
        } catch (SQLException e) {
            throw new StoreException("cannot open the store", e);
        }
    }

    private static void configure(Connection connection) throws SQLException, StoreException {
        execute(connection, "PRAGMA busy_timeout = " + BUSY_TIMEOUT_MILLIS);
        execute(connection, "PRAGMA journal_mode = WAL");
        execute(connection, "PRAGMA synchronous = FULL");
        execute(connection, "PRAGMA foreign_keys = ON");
        // A PRAGMA that did not take effect does not raise an error, so ask what applies.
        require(connection, "journal_mode", "wal");
        require(connection, "synchronous", SYNCHRONOUS_FULL);
        require(connection, "foreign_keys", "1");
    }

    private static void require(Connection connection, String pragma, String expected)
            throws SQLException, StoreException {
        String actual = single(connection, "PRAGMA " + pragma);
        if (!expected.equals(actual)) {
            throw new StoreException(pragma + " is " + actual + " and not " + expected);
        }
    }

    private static void createTablesIfNew(Connection connection)
            throws SQLException, StoreException {
        execute(connection, "BEGIN IMMEDIATE");
        try {
            String version = single(connection, "PRAGMA user_version");
            boolean empty = single(connection, "SELECT count(*) FROM sqlite_schema").equals("0");
            if (version.equals("0") && empty) {
                try (Statement sql = connection.createStatement()) {
                    sql.executeUpdate(schema());
                }
                execute(connection, "PRAGMA user_version = " + SCHEMA_VERSION);
            } else if (!version.equals(String.valueOf(SCHEMA_VERSION))) {
                throw new StoreException("not a scanner store of version " + SCHEMA_VERSION);
            }
            execute(connection, "COMMIT");
        } catch (Throwable failure) {
            rollBackAfter(failure, connection);
            throw failure;
        }
    }

    private static String schema() {
        try (InputStream in = SqliteScannerStore.class.getResourceAsStream("schema.sql")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public synchronized <T> T write(Work<T> work) throws StoreException {
        begin("BEGIN IMMEDIATE");
        T result = runOrRollBack(work);
        try {
            execute(connection, "COMMIT");
        } catch (SQLException e) {
            throw afterFailedCommit(e);
        }
        return result;
    }

    @Override
    public synchronized <T> T read(Work<T> work) throws StoreException {
        begin("BEGIN");
        T result = runOrRollBack(work);
        try {
            execute(connection, "COMMIT");
        } catch (SQLException e) {
            rollBackAfter(e, connection);
            throw new StoreException("cannot finish reading", e);
        }
        return result;
    }

    @Override
    public synchronized void close() throws StoreException {
        try {
            connection.close();
        } catch (SQLException e) {
            throw new StoreException("cannot close the store", e);
        }
    }

    /** The setting that this connection actually uses. */
    String pragma(String name) throws SQLException {
        return single(connection, "PRAGMA " + name);
    }

    private void begin(String command) throws StoreException {
        try {
            execute(connection, command);
        } catch (SQLException e) {
            throw new StoreException("cannot start a transaction", e);
        }
    }

    private <T> T runOrRollBack(Work<T> work) throws StoreException {
        try {
            return work.run(transaction);
        } catch (Throwable failure) {
            rollBackAfter(failure, connection);
            throw failure;
        }
    }

    /**
     * If the transaction can still be rolled back then it had not been committed. If not, SQLite has
     * already ended it, and the error does not say which way.
     */
    private StoreException afterFailedCommit(SQLException failure) {
        try {
            execute(connection, "ROLLBACK");
            return new StoreException("the commit was refused", failure);
        } catch (SQLException e) {
            failure.addSuppressed(e);
            return new CommitUncertainException("the commit may have taken effect", failure);
        }
    }

    /** SQLite may already have ended the transaction, and that must not hide the first failure. */
    private static void rollBackAfter(Throwable failure, Connection connection) {
        try {
            execute(connection, "ROLLBACK");
        } catch (SQLException e) {
            failure.addSuppressed(e);
        }
    }

    private static void execute(Connection connection, String command) throws SQLException {
        try (Statement sql = connection.createStatement()) {
            sql.execute(command);
        }
    }

    private static String single(Connection connection, String query) throws SQLException {
        try (Statement sql = connection.createStatement();
                ResultSet row = sql.executeQuery(query)) {
            return row.next() ? row.getString(1) : null;
        }
    }
}
