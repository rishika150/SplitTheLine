package splittheline.verification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static splittheline.core.Venue.A;
import static splittheline.core.Venue.BLUE_02;
import static splittheline.core.Venue.E;
import static splittheline.core.Venue.F;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import splittheline.core.Venue;
import splittheline.core.scanner.Outcome;
import splittheline.core.scanner.RecoveryException;
import splittheline.core.scanner.RecoveryException.Problem;

/** Damages the database behind the engine's back. A device must then refuse to start. */
class RecoveryTest {
    @TempDir Path directory;

    private Phones phones;
    private Phone a;
    private Phone e;

    /** A has given Blue 02 to E, which has used it and passed it on to F. */
    @BeforeEach
    void useTheVenue() throws Exception {
        phones = new Phones(Venue.northLawn(), directory);
        a = phones.get(A);
        e = phones.get(E);
        a.expect(Outcome.ADMITTED, a.admit(1));
        a.expect(Outcome.ADMITTED, a.admit(145));
        phones.handOver(BLUE_02, A, E);
        e.expect(Outcome.ADMITTED, e.admit(146));
        phones.export(BLUE_02, E, F);
    }

    @AfterEach
    void closeVenue() throws Exception {
        phones.close();
    }

    @Test
    void aClearedBitIsNoticed() throws Exception {
        refused(a, Problem.STATE_MISMATCH,
                "UPDATE holding SET used = zeroblob(16) WHERE ticket_group = 0");
    }

    @Test
    void aRevivedGroupIsNoticed() throws Exception {
        refused(a, Problem.STATE_MISMATCH, "UPDATE holding SET live = 1 WHERE ticket_group = 1");
    }

    @Test
    void aGroupFromNowhereIsNoticed() throws Exception {
        refused(e, Problem.STATE_MISMATCH, "INSERT INTO holding VALUES (0, 1, zeroblob(16), 1)");
    }

    @Test
    void aMissingAdmissionIsNoticed() throws Exception {
        refused(a, Problem.STATE_MISMATCH, "DELETE FROM admission WHERE ticket = 145");
    }

    @Test
    void aMissingGrantIsNoticed() throws Exception {
        refused(a, Problem.STATE_MISMATCH, "DELETE FROM outgoing_grant");
    }

    @Test
    void aMissingReceiptIsNoticed() throws Exception {
        refused(a, Problem.STATE_MISMATCH, "UPDATE outgoing_grant SET receipt = NULL");
    }

    @Test
    void aMissingRequestIsNoticed() throws Exception {
        refused(e, Problem.STATE_MISMATCH, "DELETE FROM request");
    }

    @Test
    void aMissingImportIsNoticed() throws Exception {
        refused(e, Problem.STATE_MISMATCH, "DELETE FROM incoming_grant");
    }

    @Test
    void anotherDevicesReceiptIsNoticed() throws Exception {
        byte[] foreign = phones.get(F).expect(Outcome.REQUESTED,
                phones.get(F).request(0, A)).toByteArray();
        refused(e, Problem.UNREADABLE,
                "UPDATE incoming_grant SET receipt = x'" + hex(foreign) + "'");
    }

    @Test
    void aPhaseThatNeverHappenedIsNoticed() throws Exception {
        refused(a, Problem.STATE_MISMATCH, "UPDATE enrollment SET phase = 'READY'");
    }

    @Test
    void aJournalWithoutItsLastEntryIsNoticed() throws Exception {
        refused(a, Problem.STATE_MISMATCH,
                "DELETE FROM journal WHERE sequence = (SELECT max(sequence) FROM journal)");
    }

    @Test
    void aJournalWithAGapIsNoticed() throws Exception {
        refused(a, Problem.BROKEN_JOURNAL, "DELETE FROM journal WHERE sequence = 3");
        refused(e, Problem.BROKEN_JOURNAL, "DELETE FROM journal WHERE sequence = 1");
    }

    @Test
    void aChangedJournalEntryIsNoticed() throws Exception {
        refused(a, Problem.BROKEN_JOURNAL,
                "UPDATE journal SET body = x'00000002' WHERE sequence = 3");
    }

    @Test
    void anEmptyJournalIsNoticed() throws Exception {
        refused(a, Problem.BROKEN_JOURNAL, "DELETE FROM journal");
    }

    @Test
    void undecodableRecordsAreNoticed() throws Exception {
        refused(a, Problem.UNREADABLE,
                "UPDATE holding SET used = x'000000000000000000000000000000ff'");
        refused(e, Problem.UNREADABLE, "UPDATE request SET envelope = x'00'");
    }

    @Test
    void anotherManifestIsNoticed() throws Exception {
        byte[] other = Venue.northLawn().signedManifest().toByteArray();
        refused(a, Problem.BROKEN_JOURNAL,
                "UPDATE enrollment SET manifest = x'" + hex(other) + "'");
    }

    @Test
    void aChangedDeviceIsNoticed() throws Exception {
        refused(a, Problem.BROKEN_JOURNAL, "UPDATE enrollment SET device = 2");
    }

    @Test
    void aMissingEnrollmentIsNotANewStart() throws Exception {
        refused(a, Problem.NOT_ENROLLED, "DELETE FROM enrollment");
        // Enrolling again collides with what is still on record.
        assertEquals(Outcome.STORAGE_FAILURE, a.enroll().outcome());
    }

    @Test
    void aChangedFinalHeadIsNoticed() throws Exception {
        a.expect(Outcome.CLOSED, a.finish());
        phones.get(F).expect(Outcome.IMPORTED, phones.get(F).receive(
                e.snapshot().group(BLUE_02).orElseThrow().messages().get(1).envelope()));
        byte[] foreign = e.expect(Outcome.CLOSED, e.finish()).toByteArray();
        refused(a, Problem.STATE_MISMATCH,
                "UPDATE enrollment SET final_head = x'" + hex(foreign) + "'");
    }

    /**
     * A known limit. An older copy of the whole file is consistent with itself, so nothing on the
     * device can tell. The same goes for an erased one. Storage has to be protected from both.
     */
    @Test
    void anOlderCopyOfTheWholeFileIsNotNoticed() throws Exception {
        Path copy = directory.resolve("older.db");
        execute(a.file, "PRAGMA wal_checkpoint(TRUNCATE)");
        Files.copy(a.file, copy);
        a.expect(Outcome.ADMITTED, a.admit(2));
        a.close();
        Files.move(copy, a.file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);

        a.restart();

        assertEquals(Outcome.ADMITTED, a.admit(2).outcome());
    }

    private static void refused(Phone phone, Problem expected, String damage) throws Exception {
        phone.close();
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + phone.file);
                Statement sql = connection.createStatement()) {
            for (String trigger : names(connection)) {
                sql.execute("DROP TRIGGER " + trigger);
            }
            sql.executeUpdate(damage);
        }
        String before = contents(phone.file);
        for (int attempt = 0; attempt < 2; attempt++) {
            RecoveryException refusal = assertThrows(RecoveryException.class, phone::restart);
            assertEquals(expected, refusal.problem(), refusal.getMessage());
        }
        assertEquals(before, contents(phone.file), "the evidence must be left as it was");
    }

    private static List<String> names(Connection connection) throws Exception {
        List<String> names = new ArrayList<>();
        try (Statement sql = connection.createStatement(); ResultSet row = sql.executeQuery(
                "SELECT name FROM sqlite_schema WHERE type = 'trigger'")) {
            while (row.next()) {
                names.add(row.getString(1));
            }
        }
        return names;
    }

    private static String contents(Path file) throws Exception {
        StringBuilder all = new StringBuilder();
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file);
                Statement sql = connection.createStatement()) {
            for (String table : List.of("enrollment", "journal", "holding", "admission", "request",
                    "outgoing_grant", "incoming_grant")) {
                try (ResultSet row = sql.executeQuery("SELECT * FROM " + table)) {
                    while (row.next()) {
                        for (int i = 1; i <= row.getMetaData().getColumnCount(); i++) {
                            all.append(hex(row.getBytes(i))).append(' ');
                        }
                    }
                }
            }
        }
        return all.toString();
    }

    private static void execute(Path file, String command) throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file);
                Statement sql = connection.createStatement()) {
            sql.execute(command);
        }
    }

    private static String hex(byte[] bytes) {
        return bytes == null ? "null" : java.util.HexFormat.of().formatHex(bytes);
    }
}
