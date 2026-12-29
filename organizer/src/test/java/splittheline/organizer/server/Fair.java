package splittheline.organizer.server;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import splittheline.core.Bytes;
import splittheline.core.EventManifest;
import splittheline.core.FinalHead;
import splittheline.core.JournalEntry;
import splittheline.core.RecordSigner;
import splittheline.core.SignedManifest;
import splittheline.core.scanner.Command;
import splittheline.core.scanner.Decision;
import splittheline.core.scanner.NonceSource;
import splittheline.core.scanner.Outcome;
import splittheline.core.scanner.Scanner;
import splittheline.evidence.EvidenceBatch;
import splittheline.evidence.EvidenceFile;
import splittheline.evidence.RefusedScan;
import splittheline.organizer.server.Browser.Answer;
import splittheline.sqlite.SqliteScannerStore;
import tools.jackson.databind.JsonNode;

/**
 * An event as an organizer makes it, with real engines as phones. They get only what the server shows:
 * the event code, the opening code and tickets, each read back from its picture.
 */
final class Fair implements AutoCloseable {
    static final long BLUE_02 = 1;

    final Browser organizer;
    final String path;
    private final Path directory;
    private final Map<Integer, KeyPair> keys = new TreeMap<>();
    private final Map<Integer, Phone> phones = new TreeMap<>();
    EventManifest manifest;

    /** Scanners A and B with two lanes each, spares C and D. */
    Fair(Browser organizer, Path directory) throws Exception {
        this.organizer = organizer;
        this.directory = Files.createTempDirectory(directory, "fair");
        Answer created = organizer.post("/v1/events", plan("Test fair"));
        assertEquals(201, created.status(), new String(created.body()));
        path = "/v1/events/" + created.json().path("id").asString();
        for (int device = 1; device <= 4; device++) {
            keys.put(device, IssuerKeys.generate());
        }
    }

    static Map<String, Object> plan(String name) {
        List<Map<String, Object>> lanes = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            lanes.add(Map.of("position", i, "label", "Blue 0" + (i + 1), "owner", i / 2 + 1));
        }
        return Map.of("name", name, "tickets", 500, "maxTransfers", 2, "scanners", 2, "spares", 2,
                "lanes", lanes);
    }

    KeyPair key(int device) {
        return keys.get(device);
    }

    /** Registered, sealed, joined, shown to be ready, opened. */
    Fair open() throws Exception {
        seal();
        for (int device = 1; device <= 4; device++) {
            assertEquals("ACCEPTED", outcome(phone(device).handIn()));
        }
        ok(organizer.post(path + "/open", Map.of("without", List.of())));
        byte[] start = picture("/codes/start.png");
        for (int device = 1; device <= 4; device++) {
            assertEquals(Outcome.OPENED,
                    phone(device).run(new Command.Start(Bytes.of(start))).outcome());
        }
        return this;
    }

    void seal() throws Exception {
        for (int device = 1; device <= 4; device++) {
            ok(organizer.upload(path + "/phones/" + device, "application/octet-stream",
                    key(device).getPublic().getEncoded()));
        }
        ok(organizer.post(path + "/seal", null));
        manifest = SignedManifest.decode(picture("/codes/event.png")).manifest();
    }

    void ok(Answer answer) {
        assertEquals(204, answer.status(), () -> new String(answer.body()));
    }

    byte[] picture(String code) throws Exception {
        Answer answer = organizer.get(path + code);
        assertEquals(200, answer.status(), () -> new String(answer.body()));
        return Pictures.read(answer.body());
    }

    Phone phone(int device) throws Exception {
        if (!phones.containsKey(device)) {
            phones.put(device, new Phone(device, "phone-" + device));
        }
        return phones.get(device);
    }

    JsonNode view() throws Exception {
        Answer answer = organizer.get(path);
        assertEquals(200, answer.status(), () -> new String(answer.body()));
        return answer.json();
    }

    String status() throws Exception {
        return view().path("report").path("status").asString();
    }

    List<String> incidents() throws Exception {
        List<String> keys = new ArrayList<>();
        view().path("report").path("incidents").forEach(one -> keys.add(one.path("key").asString()));
        return keys;
    }

    static String outcome(Answer answer) {
        assertEquals(200, answer.status(), () -> new String(answer.body()));
        return answer.json().path("batches").path(0).path("outcome").asString();
    }

    Outcome admit(int device, long ticket) throws Exception {
        return phone(device).admit(ticket);
    }

    void handOver(long lane, int from, int to) throws Exception {
        Bytes request = phone(to).run(new Command.Request(lane, from)).message().orElseThrow();
        Bytes grant = phone(from).run(new Command.Export(request)).message().orElseThrow();
        Bytes receipt = phone(to).run(new Command.Import(grant)).message().orElseThrow();
        assertEquals(Outcome.ACKNOWLEDGED,
                phone(from).run(new Command.Acknowledge(receipt)).outcome());
    }

    void closeAll() throws Exception {
        for (int device = 1; device <= 4; device++) {
            assertEquals(Outcome.CLOSED, phone(device).run(new Command.Close()).outcome());
        }
        ok(organizer.post(path + "/close", null));
    }

    final class Phone {
        final int id;
        private final Path file;
        private SqliteScannerStore store;
        private Scanner scanner;
        private final List<RefusedScan> refused = new ArrayList<>();

        Phone(int id, String name) throws Exception {
            this.id = id;
            this.file = directory.resolve(name + ".db");
            boolean isNew = Files.notExists(file);
            store = SqliteScannerStore.open(file);
            if (isNew) {
                byte[] event = picture("/codes/event.png");
                Scanner.enroll(store, event, SignedManifest.decode(event).manifest().issuerKey(), id,
                        key(id).getPublic(), (failure, cause) -> { });
            }
            scanner = Scanner.open(store, signer(), NonceSource.secure(), (failure, cause) -> { });
        }

        RecordSigner signer() {
            return RecordSigner.with(key(id).getPrivate());
        }

        Decision run(Command command) {
            return scanner.execute(command);
        }

        Outcome admit(long ticket) throws Exception {
            Decision decision = run(new Command.Admit(
                    Bytes.of(picture("/tickets/" + ticket + ".png"))));
            Optional<RefusedScan.Reason> reason = RefusedScan.reasonOf(decision);
            if (reason.isPresent()) {
                refused.add(new RefusedScan(refused.size() + 1, journal().size(), reason.get(),
                        decision.ticket()));
            }
            return decision.outcome();
        }

        Phone copy() throws Exception {
            store.close();
            Files.copy(file, directory.resolve("copy-" + id + ".db"));
            store = SqliteScannerStore.open(file);
            scanner = Scanner.open(store, signer(), NonceSource.secure(), (failure, cause) -> { });
            return new Phone(id, "copy-" + id);
        }

        List<JournalEntry> journal() throws Exception {
            return scanner.journalAfter(0);
        }

        Optional<FinalHead> finalHead() throws Exception {
            Optional<Bytes> head = scanner.snapshot().finalHead();
            return head.isPresent()
                    ? Optional.of(FinalHead.decode(head.get().toByteArray())) : Optional.empty();
        }

        List<EvidenceBatch> batches() throws Exception {
            return EvidenceBatch.split(manifest, id, journal(), refused, finalHead(), signer());
        }

        /** Entries from one sequence to another, with the end if it is among them. */
        EvidenceBatch part(int first, int last) throws Exception {
            List<JournalEntry> journal = journal();
            return EvidenceBatch.create(manifest, id, journal.subList(first - 1, last), List.of(),
                    last == journal.size() ? finalHead() : Optional.empty(), signer());
        }

        Answer handIn() throws Exception {
            return handIn(batches());
        }

        Answer handIn(List<EvidenceBatch> batches) throws Exception {
            return organizer.upload(path + "/evidence/files", "application/octet-stream",
                    EvidenceFile.write(batches));
        }
    }

    @Override
    public void close() throws java.io.IOException {
        try {
            for (Phone phone : phones.values()) {
                phone.store.close();
            }
        } catch (splittheline.core.scanner.StoreException e) {
            throw new java.io.IOException(e);
        }
    }
}
