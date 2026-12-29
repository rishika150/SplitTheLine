package splittheline.verification;

import java.nio.file.Path;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;
import splittheline.core.Bytes;
import splittheline.core.FinalHead;
import splittheline.core.JournalEntry;
import splittheline.core.RecordSigner;
import splittheline.core.Venue;
import splittheline.core.scanner.Command;
import splittheline.core.scanner.Decision;
import splittheline.core.scanner.LocalSnapshot;
import splittheline.core.scanner.NonceSource;
import splittheline.core.scanner.Outcome;
import splittheline.core.scanner.RecoveryException;
import splittheline.core.scanner.Scanner;
import splittheline.core.scanner.ScannerStore;
import splittheline.core.scanner.StoreException;
import splittheline.reconciliation.DeviceEvidence;
import splittheline.sqlite.SqliteScannerStore;

/** The real engine on its own real database file. Phones share nothing but the bytes passed on. */
final class Phone implements AutoCloseable {
    final Venue venue;
    final int id;
    final Path file;
    FaultyStore store;
    Scanner scanner;
    /** Replaced by tests that need the device's key to fail. Takes effect after a restart. */
    RecordSigner signer;
    /** What an operator could look up. A decision never carries any of it. */
    final List<Exception> causes = new ArrayList<>();
    private SqliteScannerStore database;

    Phone(Venue venue, int id, Path directory) throws StoreException {
        this.venue = venue;
        this.id = id;
        this.file = directory.resolve("device-" + id + ".db");
        this.signer = Venue.signer(id);
        this.database = SqliteScannerStore.open(file);
        this.store = new FaultyStore(database);
    }

    /** Enrolled, started and ready to scan. */
    static Phone ready(Venue venue, int id, Path directory) throws Exception {
        Phone phone = new Phone(venue, id, directory);
        phone.expect(Outcome.ENROLLED, phone.enroll());
        phone.restart();
        phone.expect(Outcome.OPENED, phone.start());
        return phone;
    }

    Decision enroll() {
        return enroll(venue.signedManifest().toByteArray(), Venue.issuerKey(), id, Venue.keyOf(id));
    }

    Decision enroll(byte[] manifest, PublicKey issuer, int device, PublicKey key) {
        return Scanner.enroll(store, manifest, issuer, device, key, this::failed);
    }

    private void failed(Outcome failure, Exception cause) {
        causes.add(cause);
    }

    /** From here on the engine works through this, on the same file. */
    void use(UnaryOperator<ScannerStore> storage) throws RecoveryException {
        store = new FaultyStore(storage.apply(database));
        scanner = Scanner.open(store, signer, NonceSource.secure(), this::failed);
    }

    /** Forgets everything in memory and continues from the file alone. */
    void restart() throws StoreException, RecoveryException {
        database.close();
        database = SqliteScannerStore.open(file);
        store = new FaultyStore(database);
        scanner = Scanner.open(store, signer, NonceSource.secure(), this::failed);
    }

    Decision start() {
        return scanner.execute(new Command.Start(venue.start()));
    }

    Decision admit(long ticket) {
        return scan(venue.ticket(ticket));
    }

    Decision scan(Bytes ticket) {
        return scanner.execute(new Command.Admit(ticket));
    }

    Decision request(long group, int source) {
        return scanner.execute(new Command.Request(group, source));
    }

    Decision export(Bytes request) {
        return scanner.execute(new Command.Export(request));
    }

    Decision receive(Bytes grant) {
        return scanner.execute(new Command.Import(grant));
    }

    Decision acknowledge(Bytes receipt) {
        return scanner.execute(new Command.Acknowledge(receipt));
    }

    /** Everything it could hand in: its journal, and the signed end if it has finished. */
    DeviceEvidence evidence() throws Exception {
        Optional<Bytes> head = snapshot().finalHead();
        return new DeviceEvidence(scanner.journalAfter(0),
                head.isEmpty() ? List.of() : List.of(FinalHead.decode(head.get().toByteArray())));
    }

    Decision finish() {
        return scanner.execute(new Command.Close());
    }

    LocalSnapshot snapshot() throws StoreException {
        return scanner.snapshot();
    }

    LocalSnapshot.Status status(long group) throws StoreException {
        return snapshot().group(group).map(LocalSnapshot.GroupView::status).orElse(null);
    }

    int used(long group) throws StoreException {
        return snapshot().group(group).orElseThrow().used().orElseThrow().count();
    }

    List<JournalEntry> journal() throws StoreException {
        return scanner.journalAfter(0);
    }

    /** Returns the message to pass on, if there is one. */
    Bytes expect(Outcome outcome, Decision decision) {
        if (decision.outcome() != outcome) {
            throw new AssertionError("device " + id + " expected " + outcome + " but got " + decision);
        }
        return decision.message().orElse(null);
    }

    @Override
    public void close() throws StoreException {
        database.close();
    }
}
