package splittheline.reconciliation;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import splittheline.core.Bytes;
import splittheline.core.EventManifest;
import splittheline.core.FinalHead;
import splittheline.core.JournalEntry;
import splittheline.core.Venue;
import splittheline.core.scanner.Command;
import splittheline.core.scanner.Decision;
import splittheline.core.scanner.LocalSnapshot;
import splittheline.core.scanner.NonceSource;
import splittheline.core.scanner.Outcome;
import splittheline.core.scanner.Scanner;
import splittheline.core.scanner.StoreException;
import splittheline.sqlite.SqliteScannerStore;

/** All phones of an event with real engines and databases. What they hand in is chosen by the test. */
final class Field implements AutoCloseable {
    final Venue venue;
    private final Path directory;
    private final Map<Integer, Phone> phones = new TreeMap<>();

    Field(Venue venue, Path directory) throws Exception {
        this.venue = venue;
        this.directory = Files.createTempDirectory(directory, "field");
        for (var device : venue.manifest().devices()) {
            phones.put(device.id(), new Phone(device.id(), "phone-" + device.id()));
        }
    }

    final class Phone {
        final int id;
        private final Path file;
        private SqliteScannerStore store;
        private Scanner scanner;

        private Phone(int id, String name) throws Exception {
            this.id = id;
            this.file = directory.resolve(name + ".db");
            boolean isNew = Files.notExists(file);
            store = SqliteScannerStore.open(file);
            if (isNew) {
                Scanner.enroll(store, venue.signedManifest().toByteArray(), Venue.issuerKey(), id,
                        Venue.keyOf(id), (failure, cause) -> { });
            }
            scanner = Scanner.open(store, Venue.signer(id), NonceSource.secure(),
                    (failure, cause) -> { });
            if (isNew) {
                run(new Command.Start(venue.start()));
            }
        }

        Decision run(Command command) {
            return scanner.execute(command);
        }

        /** The same phone as it is now, restored from a backup that was made in secret. */
        Phone copy() throws Exception {
            store.close();
            Files.copy(file, directory.resolve("copy-" + id + ".db"));
            store = SqliteScannerStore.open(file);
            scanner = Scanner.open(store, Venue.signer(id), NonceSource.secure(),
                    (failure, cause) -> { });
            return new Phone(id, "copy-" + id);
        }

        LocalSnapshot view() throws StoreException {
            return scanner.snapshot();
        }

        List<JournalEntry> journal() {
            try {
                return scanner.journalAfter(0);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }

        Optional<FinalHead> finalHead() {
            try {
                Optional<Bytes> head = scanner.snapshot().finalHead();
                return head.isPresent()
                        ? Optional.of(FinalHead.decode(head.get().toByteArray())) : Optional.empty();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }

        DeviceEvidence evidence() {
            return new DeviceEvidence(journal(), finalHead().stream().toList());
        }
    }

    EventManifest manifest() {
        return venue.manifest();
    }

    Phone phone(int id) {
        return phones.get(id);
    }

    Outcome admit(int device, long ticket) {
        return phone(device).run(new Command.Admit(venue.ticket(ticket))).outcome();
    }

    Bytes ask(int device, long lane, int source) {
        return phone(device).run(new Command.Request(lane, source)).message().orElseThrow();
    }

    Bytes release(int device, Bytes request) {
        return phone(device).run(new Command.Export(request)).message().orElseThrow();
    }

    Bytes take(int device, Bytes grant) {
        return phone(device).run(new Command.Import(grant)).message().orElseThrow();
    }

    void confirm(int device, Bytes receipt) {
        phone(device).run(new Command.Acknowledge(receipt));
    }

    void handOver(long lane, int from, int to) {
        confirm(from, take(to, release(from, ask(to, lane, from))));
    }

    Outcome close(int device) {
        return phone(device).run(new Command.Close()).outcome();
    }

    void closeAll() {
        for (int device : phones.keySet()) {
            Outcome outcome = close(device);
            if (outcome != Outcome.CLOSED) {
                throw new AssertionError(device + " " + outcome);
            }
        }
    }

    Map<Integer, DeviceEvidence> evidence() {
        Map<Integer, DeviceEvidence> evidence = new TreeMap<>();
        phones.forEach((id, phone) -> evidence.put(id, phone.evidence()));
        return evidence;
    }

    Report report() {
        return Reconciliation.of(manifest(), evidence());
    }

    Report report(Map<Integer, DeviceEvidence> evidence) {
        return Reconciliation.of(manifest(), evidence);
    }

    static List<String> keys(Report report) {
        return report.incidents().stream().map(Incident::key).toList();
    }

    static Incident only(Report report, Incident.Kind kind) {
        List<Incident> found = report.incidents().stream()
                .filter(incident -> incident.kind() == kind).toList();
        if (found.size() != 1) {
            throw new AssertionError(kind + " in " + report.incidents());
        }
        return found.get(0);
    }

    /** The evidence of one phone replaced. */
    Map<Integer, DeviceEvidence> with(int device, DeviceEvidence evidence) {
        Map<Integer, DeviceEvidence> all = evidence();
        all.put(device, evidence);
        return all;
    }

    /** Both histories of a phone and its copy. */
    static DeviceEvidence both(DeviceEvidence one, DeviceEvidence other) {
        List<JournalEntry> entries = new ArrayList<>(one.entries());
        entries.addAll(other.entries());
        List<FinalHead> heads = new ArrayList<>(one.finalHeads());
        heads.addAll(other.finalHeads());
        return new DeviceEvidence(entries, heads);
    }

    static DeviceEvidence without(DeviceEvidence evidence, long first, long last) {
        return new DeviceEvidence(evidence.entries().stream()
                .filter(entry -> entry.sequence() < first || entry.sequence() > last).toList(),
                evidence.finalHeads());
    }

    @Override
    public void close() throws StoreException {
        for (Phone phone : phones.values()) {
            phone.store.close();
        }
    }
}
