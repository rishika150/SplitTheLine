package splittheline.verification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static splittheline.core.Venue.A;
import static splittheline.core.Venue.BLUE_02;
import static splittheline.core.Venue.E;
import static splittheline.core.Venue.F;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import splittheline.core.Bytes;
import splittheline.core.Grant;
import splittheline.core.GrantChain;
import splittheline.core.SignedGrant;
import splittheline.core.TransferRequest;
import splittheline.core.UsedBitmap;
import splittheline.core.Venue;
import splittheline.core.scanner.Command;
import splittheline.core.scanner.Decision;
import splittheline.core.scanner.LocalSnapshot;
import splittheline.core.scanner.Outcome;
import splittheline.core.scanner.RecoveryException;
import splittheline.core.scanner.ScannerStore;
import splittheline.reconciliation.DeviceEvidence;
import splittheline.reconciliation.Incident;
import splittheline.reconciliation.Reconciliation;
import splittheline.reconciliation.Report;
import splittheline.verification.FaultyStore.Fault;
import splittheline.verification.InterruptedCommands.StopAt;
import splittheline.verification.model.UnsafeStore;
import splittheline.verification.model.UnsafeStore.Design;

/**
 * Writes down what happens in cases that no live simulator offers: unsafe designs, failing storage, a
 * killed process, damaged records, a dishonest sender and storage from a backup. The recordings are in
 * {@code docs/recorded/demonstrations.json}, and this fails if they are not what happens now. A new
 * version is written to {@code build/demonstrations.json}.
 */
class RecordedDemonstrationsTest {
    private static final Path RECORDED = Path.of("..", "docs", "recorded", "demonstrations.json");

    @TempDir Path directory;

    @Test
    void theRecordingsAreWhatHappens() throws Exception {
        List<String> recordings = new ArrayList<>();
        recordings.add(design(Design.RESTORE_WITHOUT_RECEIPT, 2, List.of(
                new Do("REQUEST", E, A), new Do("EXPORT", A, E), new Do("IMPORT", E, 0),
                new Do("ADMIT", E, 146), new Do("ADMIT", A, 146))));
        recordings.add(design(Design.FORGET_USED_TICKETS, 2, List.of(
                new Do("ADMIT", A, 145), new Do("REQUEST", E, A), new Do("EXPORT", A, E),
                new Do("IMPORT", E, 0), new Do("ADMIT", E, 145))));
        // E forgets the ticket. Only the database, which is not part of this design, refuses it then.
        recordings.add(design(Design.REAPPLY_GRANTS, 1, List.of(
                new Do("REQUEST", E, A), new Do("EXPORT", A, E), new Do("IMPORT", E, 0),
                new Do("ADMIT", E, 146), new Do("IMPORT", E, 0), new Do("ADMIT", E, 146))));
        recordings.add(aLostWrite());
        recordings.add(anUnknownCommit());
        recordings.add(killed(StopAt.BEFORE_COMMIT));
        recordings.add(killed(StopAt.AFTER_COMMIT));
        recordings.add(damagedRecords());
        recordings.add(aConflictingGrant());
        recordings.add(anOlderCopy());

        String all = "[\n" + String.join(",\n", recordings) + "\n]\n";
        Files.writeString(Path.of("build", "demonstrations.json"), all);
        assertEquals(Files.readString(RECORDED), all,
                "compare build/demonstrations.json with docs/recorded");
    }

    /**
     * The same steps with an unsafe store and with the real one.
     *
     * @param admissions how often the unsafe one lets the last ticket in
     */
    private String design(Design design, int admissions, List<Do> steps) throws Exception {
        String unsafe = played(steps, store -> new UnsafeStore(store, design), admissions);
        String real = played(steps, UnaryOperator.identity(), 1);
        assertTrue(!unsafe.equals(real));
        return recording(design.name(), "UNSAFE_DESIGN",
                run("UNSAFE", unsafe) + ",\n" + run("REAL", real));
    }

    private String played(List<Do> steps, UnaryOperator<ScannerStore> storage, int admissions)
            throws Exception {
        try (Phones phones = new Phones(Venue.northLawn(), directory)) {
            Recorder recorder = new Recorder(phones);
            for (Do step : steps) {
                phones.get(step.device).use(storage);
            }
            for (Do step : steps) {
                recorder.take(step);
            }
            // Always the ticket that the last step is about.
            assertEquals(admissions, recorder.letIn(steps.get(steps.size() - 1).other),
                    recorder.steps());
            return recorder.steps();
        }
    }

    private String aLostWrite() throws Exception {
        try (Phones phones = new Phones(Venue.northLawn(), directory)) {
            Recorder recorder = new Recorder(phones);
            phones.get(A).store.failNextWrite(Fault.LOST);
            assertEquals(Outcome.STORAGE_FAILURE, recorder.take(new Do("ADMIT", A, 145), "WRITE_FAILS"));
            recorder.restart(A);
            assertEquals(Outcome.ADMITTED, recorder.take(new Do("ADMIT", A, 145)));
            return recording("WRITE_FAILS", "STORAGE", run("REAL", recorder.steps()));
        }
    }

    private String anUnknownCommit() throws Exception {
        try (Phones phones = new Phones(Venue.northLawn(), directory)) {
            Recorder recorder = new Recorder(phones);
            phones.get(A).store.failNextWrite(Fault.COMMITTED_UNKNOWN);
            assertEquals(Outcome.OUTCOME_UNCERTAIN,
                    recorder.take(new Do("ADMIT", A, 145), "ANSWER_LOST_AFTER_COMMIT"));
            recorder.restart(A);
            assertEquals(145, phones.get(A).snapshot().lastAdmission().orElseThrow());
            assertEquals(Outcome.ALREADY_ADMITTED, recorder.take(new Do("ADMIT", A, 145)));
            return recording("COMMIT_UNKNOWN", "STORAGE", run("REAL", recorder.steps()));
        }
    }

    /** A process of its own is ended with SIGKILL. This says nothing about a loss of power. */
    private String killed(StopAt at) throws Exception {
        try (Phones phones = new Phones(Venue.northLawn(), directory)) {
            Recorder recorder = new Recorder(phones);
            recorder.take(new Do("ADMIT", A, 145));
            recorder.take(new Do("REQUEST", E, A));
            ProcessKillTest.killAt(at, phones.get(A), new Command.Export(recorder.request));
            recorder.write("EXPORT", A, "\"to\": \"E\"", "KILLED_" + at, null);
            boolean committed = at == StopAt.AFTER_COMMIT;
            assertEquals(committed ? Outcome.ALREADY_EXPORTED : Outcome.EXPORTED,
                    recorder.take(new Do("EXPORT", A, E)));
            assertEquals(Outcome.IMPORTED, recorder.take(new Do("IMPORT", E, 0)));
            assertEquals(Outcome.ALREADY_ADMITTED, recorder.take(new Do("ADMIT", E, 145)));
            return recording("KILLED_" + at, "PROCESS", run("REAL", recorder.steps()));
        }
    }

    /** Somebody clears the used tickets behind the engine's back. */
    private String damagedRecords() throws Exception {
        try (Phones phones = new Phones(Venue.northLawn(), directory)) {
            Recorder recorder = new Recorder(phones);
            Phone a = phones.get(A);
            recorder.take(new Do("ADMIT", A, 145));
            a.close();
            try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + a.file);
                    Statement sql = connection.createStatement()) {
                assertEquals(1, sql.executeUpdate(
                        "UPDATE holding SET used = zeroblob(16) WHERE ticket_group = 1"));
            }
            RecoveryException refusal = assertThrows(RecoveryException.class, a::restart);
            recorder.add("RESTART", A, "", "USED_TICKETS_CLEARED",
                    "REFUSED_TO_START", refusal.problem().name(), "null");
            return recording("DAMAGED_RECORDS", "STORAGE", run("REAL", recorder.steps()));
        }
    }

    /** Only a dishonest or copied sender can sign a second grant that contradicts the first one. */
    private String aConflictingGrant() throws Exception {
        try (Phones phones = new Phones(Venue.northLawn(), directory)) {
            Recorder recorder = new Recorder(phones);
            recorder.take(new Do("REQUEST", E, A));
            recorder.take(new Do("EXPORT", A, E));
            recorder.take(new Do("IMPORT", E, 0));
            recorder.take(new Do("ADMIT", E, 146));
            byte[] nonce = TransferRequest.decode(recorder.request.toByteArray()).nonce();
            SignedGrant second = SignedGrant.sign(Grant.create(phones.venue.manifest().digest(),
                    BLUE_02, 1, A, E, nonce, new byte[32],
                    UsedBitmap.empty().with(0).toByteArray()), Venue.signer(A));
            Decision decision =
                    phones.get(E).receive(Bytes.of(GrantChain.of(second).encoded()));
            assertEquals(Outcome.CONFLICTING_GRANT, decision.outcome());
            recorder.write("IMPORT", E, "", "SECOND_CONTRADICTORY_GRANT", decision);
            assertEquals(Outcome.ALREADY_ADMITTED, recorder.take(new Do("ADMIT", E, 146)));
            return recording("CONFLICTING_GRANT", "DISHONEST_SENDER", run("REAL", recorder.steps()));
        }
    }

    /**
     * The limit of the design. A phone cannot tell that its whole storage is an older copy, so a ticket
     * is admitted twice. Afterwards the journals show it, and neither of them is believed over the other.
     */
    private String anOlderCopy() throws Exception {
        try (Phones phones = new Phones(Venue.northLawn(), directory)) {
            Recorder recorder = new Recorder(phones);
            Phone a = phones.get(A);
            recorder.take(new Do("ADMIT", A, 145));
            recorder.take(new Do("REQUEST", E, A));
            a.close();
            byte[] older = Files.readAllBytes(a.file);
            a.restart();
            recorder.take(new Do("EXPORT", A, E));
            recorder.take(new Do("IMPORT", E, 0));
            assertEquals(Outcome.ADMITTED, recorder.take(new Do("ADMIT", E, 146)));
            a.close();
            Files.write(a.file, older);
            a.restart();
            recorder.write("RESTART", A, "", "OLDER_COPY", null);
            assertEquals(Outcome.ADMITTED, recorder.take(new Do("ADMIT", A, 146)));
            assertEquals(2, recorder.letIn(146));

            Map<Integer, DeviceEvidence> evidence = new HashMap<>();
            for (int device : List.of(A, E)) {
                assertEquals(Outcome.CLOSED, phones.get(device).finish().outcome());
                evidence.put(device, phones.get(device).evidence());
            }
            Report report = Reconciliation.of(phones.venue.manifest(), evidence);
            assertEquals(Report.Status.CONTRADICTORY, report.status());
            assertEquals(1, report.totals().admittedAgain());
            assertEquals(2, report.incidents().stream()
                    .filter(incident -> incident.kind() == Incident.Kind.DUPLICATE_ADMISSION)
                    .findFirst().orElseThrow().evidence().size(), "both records are kept");
            recorder.write("COMPARE", A, "", null, report.status().name(),
                    Incident.Kind.DUPLICATE_ADMISSION.name());
            return recording("OLDER_COPY", "CONFLICTING_HISTORY", run("REAL", recorder.steps()));
        }
    }

    /** @param other the source of a request, the recipient of a grant, a ticket, or nothing */
    private record Do(String command, int device, int other) {}

    /** Gives commands to real engines and writes down what each one answered and has on record then. */
    private static final class Recorder {
        private final Phones phones;
        private final List<String> steps = new ArrayList<>();
        private final List<Integer> involved = new ArrayList<>(List.of(A));
        private final List<Integer> letIn = new ArrayList<>();
        private Bytes request;
        private Bytes grant;

        Recorder(Phones phones) {
            this.phones = phones;
        }

        Outcome take(Do step) throws Exception {
            return take(step, null);
        }

        Outcome take(Do step, String fault) throws Exception {
            Phone phone = phones.get(step.device);
            if (!involved.contains(step.device)) {
                involved.add(step.device);
            }
            Decision decision = switch (step.command) {
                case "ADMIT" -> phone.admit(step.other);
                case "REQUEST" -> phone.request(BLUE_02, step.other);
                case "EXPORT" -> phone.export(request);
                case "IMPORT" -> phone.receive(grant);
                default -> throw new IllegalArgumentException(step.command);
            };
            if (step.command.equals("REQUEST")) {
                request = decision.message().orElse(request);
            } else if (step.command.equals("EXPORT")) {
                grant = decision.message().orElse(grant);
            }
            if (decision.admits()) {
                letIn.add(step.other);
            }
            write(step.command, step.device, switch (step.command) {
                case "ADMIT" -> "\"ticket\": " + step.other;
                case "REQUEST" -> "\"from\": \"" + name(step.other) + "\"";
                case "EXPORT" -> "\"to\": \"" + name(step.other) + "\"";
                default -> "";
            }, fault, decision);
            return decision.outcome();
        }

        void restart(int device) throws Exception {
            phones.get(device).restart();
            write("RESTART", device, "", null, null);
        }

        int letIn(int ticket) {
            return (int) letIn.stream().filter(one -> one == ticket).count();
        }

        void write(String command, int device, String more, String fault, Decision decision)
                throws Exception {
            write(command, device, more, fault,
                    decision == null ? null : decision.outcome().name(),
                    decision == null ? null : decision.detail().map(Enum::name).orElse(null));
        }

        void write(String command, int device, String more, String fault, String answer,
                String detail) throws Exception {
            List<String> records = new ArrayList<>();
            for (int id : involved) {
                LocalSnapshot snapshot = phones.get(id).snapshot();
                String lane = snapshot.group(BLUE_02).map(view -> "\"" + view.status() + "\"")
                        .orElse("null");
                List<String> used = new ArrayList<>();
                snapshot.group(BLUE_02).flatMap(LocalSnapshot.GroupView::used).ifPresent(bits -> {
                    for (int position = 0; position < 125; position++) {
                        if (bits.isUsed(position)) {
                            used.add(Integer.toString(126 + position));
                        }
                    }
                });
                records.add("\"" + name(id) + "\": {\"lane\": " + lane + ", \"used\": ["
                        + String.join(", ", used) + "], \"journal\": " + snapshot.journalLength()
                        + "}");
            }
            add(command, device, more, fault, answer, detail, "{" + String.join(", ", records) + "}");
        }

        void add(String command, int device, String more, String fault, String answer,
                String detail, String records) {
            steps.add("        {\"do\": \"" + command + "\", \"scanner\": \"" + name(device) + "\""
                    + (more.isEmpty() ? "" : ", " + more) + ", \"fault\": " + quoted(fault)
                    + ", \"answer\": " + quoted(answer) + ", \"detail\": " + quoted(detail)
                    + ",\n         \"records\": " + records + "}");
        }

        String steps() {
            return String.join(",\n", steps);
        }
    }

    private static String recording(String id, String kind, String runs) {
        assertTrue(!runs.isEmpty());
        return "  {\n    \"id\": \"" + id + "\",\n    \"kind\": \"" + kind + "\",\n    \"runs\": [\n"
                + runs + "\n    ]\n  }";
    }

    private static String run(String with, String steps) {
        return "      {\"engine\": \"" + with + "\", \"steps\": [\n" + steps + "\n      ]}";
    }

    private static String quoted(String text) {
        return text == null ? "null" : "\"" + text + "\"";
    }

    private static String name(int device) {
        return String.valueOf((char) ('A' + device - 1));
    }
}
