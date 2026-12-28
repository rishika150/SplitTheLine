package splittheline.verification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static splittheline.core.Venue.A;
import static splittheline.core.Venue.B;
import static splittheline.core.Venue.BLUE_01;
import static splittheline.core.Venue.BLUE_02;
import static splittheline.core.Venue.E;
import static splittheline.verification.Phones.assertUnchanged;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.security.InvalidKeyException;
import java.security.ProviderException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import splittheline.core.Bytes;
import splittheline.core.GrantChain;
import splittheline.core.RecordSigner;
import splittheline.core.Venue;
import splittheline.core.scanner.Decision;
import splittheline.core.scanner.LocalSnapshot.Status;
import splittheline.core.scanner.Outcome;
import splittheline.verification.FaultyStore.Fault;
import splittheline.verification.Phones.Attempt;

/** Storage and keys that fail. No failure may look like success or cost a group its only holder. */
class FaultTest {
    @TempDir Path directory;

    private Phones phones;
    private Phone a;
    private Phone e;

    @BeforeEach
    void openVenue() throws Exception {
        phones = new Phones(Venue.northLawn(), directory);
        a = phones.get(A);
        e = phones.get(E);
    }

    @AfterEach
    void closeVenue() throws Exception {
        phones.close();
    }

    @Test
    void everyStepIsOneTheEngineCanTake() throws Exception {
        for (Step step : everyStep()) {
            assertEquals(step.success, step.attempt.run().outcome());
        }
        GrantChain.decode(a.store.read(tx -> tx.outgoing(BLUE_02)).orElseThrow().chain().encoded())
                .verifyFor(phones.venue.manifest(), E);
        assertTrue(e.snapshot().finalHead().isPresent());
    }

    @Test
    void aFailedWriteStoresNothingAndMayBeRetried() throws Exception {
        for (Step step : everyStep()) {
            Phone phone = step.phone;
            assertUnchanged(phone, Outcome.STORAGE_FAILURE, () -> {
                phone.store.failNextWrite(Fault.LOST);
                return step.attempt.run();
            });
            assertEquals(step.success, step.attempt.run().outcome());
        }
    }

    /** SQLite itself refuses each table's write in turn, wherever it falls in the transaction. */
    @Test
    void aWriteThatSqliteRefusesStoresNothing() throws Exception {
        for (Step step : everyStep()) {
            for (String table : step.tables) {
                for (String action : List.of("ABORT", "ROLLBACK")) {
                    execute(step.phone.file, "CREATE TRIGGER refuse BEFORE " + table
                            + " BEGIN SELECT RAISE(" + action + ", 'injected'); END");
                    assertUnchanged(step.phone, Outcome.STORAGE_FAILURE, step.attempt);
                    execute(step.phone.file, "DROP TRIGGER refuse");
                }
            }
            assertEquals(step.success, step.attempt.run().outcome());
        }
    }

    @Test
    void anUncertainAdmissionThatWasStoredIsNeverShownAsSuccess() throws Exception {
        a.store.failNextWrite(Fault.COMMITTED_UNKNOWN);

        Decision decision = a.admit(145);

        assertEquals(Outcome.OUTCOME_UNCERTAIN, decision.outcome());
        assertFalse(decision.admits());
        assertEquals(145, decision.ticket().orElseThrow());
        a.restart();
        assertEquals(145, a.snapshot().lastAdmission().orElseThrow());
        assertUnchanged(a, Outcome.ALREADY_ADMITTED, () -> a.admit(145));
    }

    @Test
    void anUncertainAdmissionThatWasLostMayBeScannedAgain() throws Exception {
        assertUnchanged(a, Outcome.STORAGE_FAILURE, () -> {
            a.store.failNextWrite(Fault.LOST_UNKNOWN);
            return a.admit(145);
        });
        assertEquals(Outcome.ADMITTED, a.admit(145).outcome());
    }

    @Test
    void anUncertainAdmissionThatCannotBeCheckedStaysUncertain() throws Exception {
        for (Fault fault : List.of(Fault.COMMITTED_UNKNOWN, Fault.LOST_UNKNOWN)) {
            a.store.failNextWrite(fault);
            a.store.setUnreadable(true);
            assertEquals(Outcome.OUTCOME_UNCERTAIN, a.admit(145 + fault.ordinal()).outcome());
            a.store.setUnreadable(false);
        }
    }

    /** Whether or not the first commit counted, the device ends up with one stored result. */
    @Test
    void otherUncertainCommitsAreSettledFromTheRecords() throws Exception {
        for (Fault fault : List.of(Fault.COMMITTED_UNKNOWN, Fault.LOST_UNKNOWN)) {
            try (Phones fresh = new Phones(Venue.northLawn(), directory)) {
                phones.close();
                phones = fresh;
                a = fresh.get(A);
                e = fresh.get(E);
                for (Step step : everyStep()) {
                    if (step.success == Outcome.ADMITTED) {
                        step.attempt.run();
                        continue;
                    }
                    step.phone.store.failNextWrite(fault);
                    Decision settled = step.attempt.run();
                    Outcome.Kind expected = fault == Fault.COMMITTED_UNKNOWN
                            ? Outcome.Kind.REPEATED : Outcome.Kind.DONE;
                    assertEquals(expected, settled.outcome().kind(), settled.toString());

                    step.phone.restart();
                    Decision again = step.attempt.run();
                    assertEquals(Outcome.Kind.REPEATED, again.outcome().kind());
                    assertEquals(settled.message(), again.message());
                }
            }
        }
    }

    @Test
    void enrollmentSurvivesTheSameFaults() throws Exception {
        for (Fault fault : Fault.values()) {
            try (Phones other = new Phones(Venue.northLawn(), directory);
                    Phone phone = new Phone(other.venue, B, other.directory())) {
                phone.store.failNextWrite(fault);
                Outcome outcome = phone.enroll().outcome();
                assertEquals(switch (fault) {
                    case LOST -> Outcome.STORAGE_FAILURE;
                    case COMMITTED_UNKNOWN -> Outcome.ALREADY_ENROLLED;
                    case LOST_UNKNOWN -> Outcome.ENROLLED;
                }, outcome);
                phone.enroll();
                phone.restart();
                assertEquals(2, phone.snapshot().groups().size());
            }
        }
    }

    /** The case that would strand a group: given up, with a grant that nobody accepts. */
    @Test
    void aBadSignatureNeverCostsTheSenderItsGroup() throws Exception {
        Bytes request = e.expect(Outcome.REQUESTED, e.request(BLUE_02, A));
        long ticket = 126;
        for (Map.Entry<String, RecordSigner> bad : badSigners().entrySet()) {
            a.signer = bad.getValue();
            a.restart();
            assertUnchanged(a, Outcome.SIGNING_FAILED, () -> a.export(request));
            assertEquals(Status.ACTIVE, a.status(BLUE_02), bad.getKey());
            assertEquals(Outcome.ADMITTED, a.admit(ticket++).outcome(), bad.getKey());
        }
        a.signer = Venue.signer(A);
        a.restart();

        Bytes grant = a.expect(Outcome.EXPORTED, a.export(request));

        e.expect(Outcome.IMPORTED, e.receive(grant));
        assertEquals(ticket - 126, e.used(BLUE_02));
    }

    @Test
    void aBadSignatureStoresNoRequestImportOrClosure() throws Exception {
        Bytes grant = phones.export(BLUE_02, A, E);
        for (RecordSigner bad : badSigners().values()) {
            e.signer = bad;
            e.restart();
            assertUnchanged(e, Outcome.SIGNING_FAILED, () -> e.request(BLUE_01, A));
            assertUnchanged(e, Outcome.SIGNING_FAILED, () -> e.receive(grant));
            assertEquals(Outcome.TRANSFER_PENDING, e.admit(146).outcome());
            a.signer = bad;
            a.restart();
            assertUnchanged(a, Outcome.SIGNING_FAILED, a::finish);
        }
        e.signer = Venue.signer(E);
        e.restart();
        e.expect(Outcome.IMPORTED, e.receive(grant));
    }

    /**
     * The answer names the kind of failure and nothing about its inside. The cause is there for an
     * operator, and does not repeat tickets, messages or paths either.
     */
    @Test
    void causesReachTheLogAndNotTheAnswer() throws Exception {
        execute(a.file, "CREATE TRIGGER refuse BEFORE INSERT ON journal"
                + " BEGIN SELECT RAISE(ABORT, 'disk trouble'); END");
        Decision refused = a.admit(145);
        execute(a.file, "DROP TRIGGER refuse");
        diagnosed(refused, Outcome.STORAGE_FAILURE, "disk trouble");

        a.store.failNextWrite(Fault.COMMITTED_UNKNOWN);
        diagnosed(a.admit(145), Outcome.OUTCOME_UNCERTAIN, "injected");
        a.store.failNextWrite(Fault.COMMITTED_UNKNOWN);
        a.store.setUnreadable(true);
        assertEquals(Outcome.OUTCOME_UNCERTAIN, a.admit(146).outcome());
        a.store.setUnreadable(false);
        assertEquals(2, a.causes.size(), "both the commit and the failed check");
        a.causes.clear();

        Bytes request = e.expect(Outcome.REQUESTED, e.request(BLUE_02, A));
        a.store.failNextWrite(Fault.COMMITTED_UNKNOWN);
        assertEquals(Outcome.ALREADY_EXPORTED, a.export(request).outcome());
        assertEquals(1, a.causes.size(), "a settled commit is still worth knowing about");

        for (Map.Entry<String, RecordSigner> bad : badSigners().entrySet()) {
            e.signer = bad.getValue();
            e.restart();
            diagnosed(e.request(BLUE_01, A), Outcome.SIGNING_FAILED, "");
        }
        a.store.failNextWrite(Fault.LOST);
        a.causes.clear();
        diagnosed(a.enroll(), a, Outcome.STORAGE_FAILURE, "injected");
    }

    private void diagnosed(Decision decision, Outcome expected, String cause) {
        diagnosed(decision, expected == Outcome.SIGNING_FAILED ? e : a, expected, cause);
    }

    private void diagnosed(Decision decision, Phone phone, Outcome expected, String cause) {
        assertEquals(expected, decision.outcome());
        assertEquals(1, phone.causes.size());
        StringWriter trace = new StringWriter();
        phone.causes.get(0).printStackTrace(new PrintWriter(trace));
        phone.causes.clear();
        String log = trace.toString();
        assertTrue(log.contains(cause), log);
        assertFalse(log.contains(directory.toString()), log);
        String ticket = HexFormat.of().formatHex(phones.venue.ticket(145).toByteArray(), 0, 34);
        assertFalse(log.toLowerCase(Locale.ROOT).contains(ticket), log);
        String answer = decision.toString();
        assertFalse(answer.contains("Exception") || answer.contains("SQL")
                || !cause.isEmpty() && answer.contains(cause), answer);
    }

    private static Map<String, RecordSigner> badSigners() {
        Map<String, RecordSigner> bad = new LinkedHashMap<>();
        bad.put("missing key", record -> {
            throw new InvalidKeyException("injected");
        });
        bad.put("failing hardware", record -> {
            throw new ProviderException("injected");
        });
        bad.put("no answer", record -> null);
        bad.put("another device's key", Venue.signer(B));
        bad.put("other content", record -> Venue.signer(A).sign(new byte[107]));
        bad.put("truncated", record -> Arrays.copyOf(Venue.signer(A).sign(record), 40));
        return bad;
    }

    private record Step(Phone phone, Outcome success, Attempt attempt, List<String> tables) {}

    /** One of each command that writes, to be run in this order. */
    private List<Step> everyStep() {
        Bytes[] request = new Bytes[1];
        Bytes[] grant = new Bytes[1];
        Bytes[] receipt = new Bytes[1];
        return List.of(
                new Step(a, Outcome.ADMITTED, () -> a.admit(145), List.of(
                        "INSERT ON journal", "INSERT ON admission", "UPDATE ON holding")),
                new Step(e, Outcome.REQUESTED, () -> kept(request, e.request(BLUE_02, A)),
                        List.of("INSERT ON journal", "INSERT ON request")),
                new Step(a, Outcome.EXPORTED, () -> kept(grant, a.export(request[0])), List.of(
                        "INSERT ON journal", "UPDATE ON holding", "INSERT ON outgoing_grant")),
                new Step(e, Outcome.IMPORTED, () -> kept(receipt, e.receive(grant[0])), List.of(
                        "INSERT ON journal", "INSERT ON holding", "INSERT ON incoming_grant")),
                new Step(a, Outcome.ACKNOWLEDGED, () -> a.acknowledge(receipt[0]),
                        List.of("INSERT ON journal", "UPDATE ON outgoing_grant")),
                new Step(e, Outcome.CLOSED, e::finish,
                        List.of("INSERT ON journal", "UPDATE ON enrollment")));
    }

    private static Decision kept(Bytes[] slot, Decision decision) {
        decision.message().ifPresent(message -> slot[0] = message);
        return decision;
    }

    private static void execute(Path file, String command) throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file);
                Statement sql = connection.createStatement()) {
            sql.execute("PRAGMA busy_timeout = 5000");
            sql.execute(command);
        }
    }
}
