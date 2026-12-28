package splittheline.simulator;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import splittheline.core.Bytes;
import splittheline.core.JournalEntry;
import splittheline.core.scanner.Command;
import splittheline.core.scanner.Decision;
import splittheline.core.scanner.FailureLog;
import splittheline.core.scanner.LocalSnapshot;
import splittheline.core.scanner.NonceSource;
import splittheline.core.scanner.Outcome;
import splittheline.core.scanner.RecoveryException;
import splittheline.core.scanner.Scanner;
import splittheline.core.scanner.ScannerStore;
import splittheline.core.scanner.StoreException;
import splittheline.sqlite.SqliteScannerStore;

/**
 * One device: the real engine on a database file of its own. It has no way to reach another device,
 * the server or the run. Everything it learns arrives through these methods.
 */
final class VirtualScanner implements AutoCloseable {
    enum Power { RUNNING, OFF, LOST }

    private final int id;
    private final Path file;
    private final SyntheticEvent event;
    private final FailureLog failures;
    private final UnaryOperator<ScannerStore> storage;

    private Power power = Power.OFF;
    private boolean connected = true;
    private SqliteScannerStore database;
    private Scanner scanner;
    /** Requests read by the camera and not stored by the engine. A restart forgets them. */
    private final Map<String, Bytes> requestsRead = new LinkedHashMap<>();

    /** @param storage wraps the store, so that tests can make it fail */
    VirtualScanner(
            int id, Path file, SyntheticEvent event, FailureLog failures,
            UnaryOperator<ScannerStore> storage) {
        this.id = id;
        this.file = file;
        this.event = event;
        this.failures = failures;
        this.storage = storage;
    }

    /** Sets up the empty storage from the signed manifest and starts the scanner. */
    void enroll() throws StoreException, RecoveryException {
        try (SqliteScannerStore empty = SqliteScannerStore.open(file)) {
            Decision decision = Scanner.enroll(empty, event.signedManifest().toByteArray(),
                    event.issuerKey(), id, event.keyOf(id), failures);
            if (decision.outcome() != Outcome.ENROLLED) {
                throw new IllegalStateException("enrollment answered " + decision.outcome());
            }
        }
        start();
    }

    /** Opens the storage and lets the engine check it. This is all that a start has to go on. */
    void start() throws StoreException, RecoveryException {
        SqliteScannerStore opened = SqliteScannerStore.open(file);
        try {
            scanner = Scanner.open(
                    storage.apply(opened), event.signerOf(id), NonceSource.secure(), failures);
        } catch (RecoveryException | RuntimeException e) {
            opened.close();
            throw e;
        }
        database = opened;
        power = Power.RUNNING;
    }

    /** Ends the process. Only the file is left. */
    void stop() throws StoreException {
        power = Power.OFF;
        scanner = null;
        requestsRead.clear();
        if (database != null) {
            SqliteScannerStore closing = database;
            database = null;
            closing.close();
        }
    }

    void lose() throws StoreException, IOException {
        stop();
        for (String suffix : List.of("", "-wal", "-shm")) {
            Files.deleteIfExists(file.resolveSibling(file.getFileName() + suffix));
        }
        power = Power.LOST;
    }

    Decision execute(Command command) {
        return scanner.execute(command);
    }

    LocalSnapshot snapshot() throws StoreException {
        return scanner.snapshot();
    }

    List<JournalEntry> journalAfter(long sequence) throws StoreException {
        return scanner.journalAfter(sequence);
    }

    int id() {
        return id;
    }

    String name() {
        return SyntheticEvent.nameOf(id);
    }

    Power power() {
        return power;
    }

    boolean isRunning() {
        return power == Power.RUNNING;
    }

    /** Whether the venue server can be reached. Reading another scanner's screen does not need it. */
    boolean isConnected() {
        return connected;
    }

    void setConnected(boolean connected) {
        this.connected = connected;
    }

    Map<String, Bytes> requestsRead() {
        return requestsRead;
    }

    @Override
    public void close() throws StoreException {
        stop();
    }
}
