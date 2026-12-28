package splittheline.verification;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/** The smallest durable record of one group leaving one device. A probe, not the scanner's schema. */
final class HandoverStore implements AutoCloseable {
    static final int SYNCHRONOUS_FULL = 2;

    interface Signer {
        byte[] envelopeFor(byte[] committedBitmap) throws Exception;
    }

    interface BeforeCommit {
        void run(byte[] envelope) throws Exception;
    }

    record State(String status, byte[] bitmap, byte[] envelope, int journalRows) {}

    private final Connection connection;

    private HandoverStore(Connection connection) {
        this.connection = connection;
    }

    static HandoverStore open(Path file) throws SQLException {
        Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file);
        try {
            try (Statement sql = connection.createStatement()) {
                sql.execute("PRAGMA busy_timeout = 0");
                sql.execute("PRAGMA journal_mode = WAL");
                sql.execute("PRAGMA synchronous = FULL");
            }
            requireDurable(connection);
            return new HandoverStore(connection);
        } catch (SQLException | RuntimeException e) {
            connection.close();
            throw e;
        }
    }

    /** Asks SQLite what is in effect. A PRAGMA that was not applied does not raise an error. */
    static void requireDurable(Connection connection) throws SQLException {
        String mode = pragma(connection, "journal_mode");
        String synchronous = pragma(connection, "synchronous");
        if (!"wal".equals(mode) || !String.valueOf(SYNCHRONOUS_FULL).equals(synchronous)) {
            throw new IllegalStateException(
                    "writer is not durable: journal_mode=" + mode + " synchronous=" + synchronous);
        }
    }

    void createWithLiveGroup(byte[] bitmap) throws SQLException {
        try (Statement sql = connection.createStatement()) {
            sql.execute("BEGIN IMMEDIATE");
            sql.execute("CREATE TABLE holding (id INTEGER PRIMARY KEY CHECK (id = 1),"
                    + " status TEXT NOT NULL CHECK (status IN ('LIVE', 'SPENT')),"
                    + " bitmap BLOB NOT NULL CHECK (length(bitmap) = 16)) STRICT");
            sql.execute("CREATE TABLE outgoing_grant (id INTEGER PRIMARY KEY CHECK (id = 1),"
                    + " envelope BLOB NOT NULL) STRICT");
            sql.execute("CREATE TABLE journal (sequence INTEGER PRIMARY KEY,"
                    + " action TEXT NOT NULL) STRICT");
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO holding VALUES (1, 'LIVE', ?)")) {
                insert.setBytes(1, bitmap);
                insert.executeUpdate();
            }
            sql.execute("COMMIT");
        }
    }

    /**
     * Gives up the group and returns the grant to display. Calling it again returns the saved bytes.
     * The bitmap is read, signed and stored under one writer lock.
     */
    byte[] relinquish(Signer signer, BeforeCommit beforeCommit) throws Exception {
        execute("BEGIN IMMEDIATE");
        try {
            State state = read();
            byte[] envelope;
            if (state.status().equals("SPENT")) {
                envelope = state.envelope();
            } else {
                envelope = signer.envelopeFor(state.bitmap());
                store(envelope);
                beforeCommit.run(envelope);
            }
            execute("COMMIT");
            return envelope;
        } catch (Throwable failure) {
            rollBackAfter(failure);
            throw failure;
        }
    }

    /** SQLite may already have ended the transaction, and that must not hide why the export failed. */
    private void rollBackAfter(Throwable failure) {
        try {
            execute("ROLLBACK");
        } catch (SQLException e) {
            failure.addSuppressed(e);
        }
    }

    State read() throws SQLException {
        try (Statement sql = connection.createStatement();
                ResultSet row = sql.executeQuery("SELECT status, bitmap,"
                        + " (SELECT envelope FROM outgoing_grant),"
                        + " (SELECT count(*) FROM journal WHERE action = 'EXPORT') FROM holding")) {
            if (!row.next()) {
                throw new IllegalStateException("holding row is missing");
            }
            return new State(row.getString(1), row.getBytes(2), row.getBytes(3), row.getInt(4));
        }
    }

    String pragma(String name) throws SQLException {
        return pragma(connection, name);
    }

    @Override
    public void close() throws SQLException {
        connection.close();
    }

    private void store(byte[] envelope) throws SQLException {
        try (Statement sql = connection.createStatement()) {
            int changed = sql.executeUpdate(
                    "UPDATE holding SET status = 'SPENT' WHERE id = 1 AND status = 'LIVE'");
            if (changed != 1) {
                throw new IllegalStateException("group was not live");
            }
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO outgoing_grant VALUES (1, ?)")) {
                insert.setBytes(1, envelope);
                insert.executeUpdate();
            }
            sql.executeUpdate("INSERT INTO journal (action) VALUES ('EXPORT')");
        }
    }

    private void execute(String command) throws SQLException {
        try (Statement sql = connection.createStatement()) {
            sql.execute(command);
        }
    }

    private static String pragma(Connection connection, String name) throws SQLException {
        try (Statement sql = connection.createStatement();
                ResultSet row = sql.executeQuery("PRAGMA " + name)) {
            return row.next() ? row.getString(1) : null;
        }
    }
}
