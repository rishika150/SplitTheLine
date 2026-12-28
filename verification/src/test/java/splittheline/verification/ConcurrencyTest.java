package splittheline.verification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static splittheline.core.Venue.A;
import static splittheline.core.Venue.BLUE_02;
import static splittheline.core.Venue.E;
import static splittheline.core.Venue.F;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import splittheline.core.Bytes;
import splittheline.core.GrantChain;
import splittheline.core.RecordSigner;
import splittheline.core.UsedBitmap;
import splittheline.core.Venue;
import splittheline.core.scanner.Command;
import splittheline.core.scanner.Decision;
import splittheline.core.scanner.NonceSource;
import splittheline.core.scanner.Outcome;
import splittheline.core.scanner.Scanner;
import splittheline.sqlite.SqliteScannerStore;

/**
 * Several engines on one device's database, each with its own connection. They share no Java lock, so
 * only the database can be what keeps them apart.
 */
class ConcurrencyTest {
    private static final int ENGINES = 6;
    private static final int ROUNDS = 25;
    private static final long WAIT_SECONDS = 20;

    @TempDir Path directory;

    private final ExecutorService threads = Executors.newFixedThreadPool(ENGINES);
    private final List<SqliteScannerStore> stores = new ArrayList<>();
    private Phones phones;

    @BeforeEach
    void openVenue() throws Exception {
        phones = new Phones(Venue.northLawn(), directory);
    }

    @AfterEach
    void closeEverything() throws Exception {
        threads.shutdownNow();
        for (SqliteScannerStore store : stores) {
            store.close();
        }
        phones.close();
    }

    @Test
    void oneOfManySimultaneousScansOfATicketIsAdmitted() throws Exception {
        List<Scanner> engines = engines(phones.get(A), ENGINES);
        for (int round = 0; round < ROUNDS; round++) {
            Bytes ticket = phones.venue.ticket(126 + round);
            List<Outcome> outcomes = outcomes(together(engines, new Command.Admit(ticket)));
            assertEquals(1, count(outcomes, Outcome.ADMITTED), outcomes.toString());
            assertEquals(ENGINES - 1, count(outcomes, Outcome.ALREADY_ADMITTED));
        }
        assertEquals(ROUNDS, phones.get(A).used(BLUE_02));
        phones.get(A).restart();
    }

    /** They all change the same bitmap, so a lost update would show. */
    @Test
    void simultaneousScansOfDifferentTicketsAllCount() throws Exception {
        List<Scanner> engines = engines(phones.get(A), ENGINES);
        int next = 126;
        for (int round = 0; round < ROUNDS && next + ENGINES <= 251; round++) {
            List<Command> commands = new ArrayList<>();
            for (int i = 0; i < ENGINES; i++) {
                commands.add(new Command.Admit(phones.venue.ticket(next++)));
            }
            assertEquals(ENGINES,
                    count(outcomes(together(engines, commands)), Outcome.ADMITTED));
        }
        assertEquals(next - 126, phones.get(A).used(BLUE_02));
        phones.get(A).restart();
    }

    /** Whichever commits first, the ticket is used once and the grant agrees about it. */
    @Test
    void aScanRacingAnExportIsInheritedOrRefused() throws Exception {
        Set<Outcome> seen = new HashSet<>();
        for (int round = 0; round < ROUNDS; round++) {
            try (Phones fresh = new Phones(phones.venue, directory)) {
                Phone e = fresh.get(E);
                Bytes request = e.expect(Outcome.REQUESTED, e.request(BLUE_02, A));
                List<Scanner> engines = engines(fresh.get(A), 2);
                // Alternate which one is submitted first, so that both orders occur.
                Command scan = new Command.Admit(phones.venue.ticket(145));
                Command export = new Command.Export(request);
                List<Decision> decisions = together(engines,
                        round % 2 == 0 ? List.of(scan, export) : List.of(export, scan));
                Decision scanned = decisions.get(round % 2);
                Decision exported = decisions.get(1 - round % 2);
                closeEngines();

                assertEquals(Outcome.EXPORTED, exported.outcome());
                boolean inherited = usedIn(exported.message().orElseThrow()).isUsed(19);
                assertEquals(scanned.admits(), inherited);
                seen.add(scanned.outcome());
                e.expect(Outcome.IMPORTED, e.receive(exported.message().orElseThrow()));
                assertEquals(!scanned.admits(), e.admit(145).admits());
            }
        }
        System.out.println("evidence: scan racing export ended as " + seen);
        assertTrue(Set.of(Outcome.ADMITTED, Outcome.TRANSFER_PENDING).containsAll(seen));
    }

    /** The export is held open in the middle of its transaction. The scan has to wait for it. */
    @Test
    void aScanDuringAnExportWaitsAndIsRefused() throws Exception {
        Phone e = phones.get(E);
        Bytes request = e.expect(Outcome.REQUESTED, e.request(BLUE_02, A));
        CountDownLatch signing = new CountDownLatch(1);
        CountDownLatch proceed = new CountDownLatch(1);
        Scanner exporter = engine(phones.get(A), record -> {
            signing.countDown();
            await(proceed);
            return Venue.signer(A).sign(record);
        });
        Scanner scanner = engine(phones.get(A), Venue.signer(A));

        Future<Decision> export =
                threads.submit(() -> exporter.execute(new Command.Export(request)));
        await(signing);
        Future<Decision> scan = threads.submit(
                () -> scanner.execute(new Command.Admit(phones.venue.ticket(145))));
        assertThrows(TimeoutException.class, () -> scan.get(300, TimeUnit.MILLISECONDS));
        proceed.countDown();

        Decision exported = export.get(WAIT_SECONDS, TimeUnit.SECONDS);
        assertEquals(Outcome.EXPORTED, exported.outcome());
        assertEquals(Outcome.TRANSFER_PENDING,
                scan.get(WAIT_SECONDS, TimeUnit.SECONDS).outcome());
        assertFalse(usedIn(exported.message().orElseThrow()).isUsed(19));
    }

    /** The other order. The scan holds the lock, and the export has to include it. */
    @Test
    void anExportDuringAScanWaitsAndIncludesIt() throws Exception {
        Phone a = phones.get(A);
        Phone e = phones.get(E);
        Bytes request = e.expect(Outcome.REQUESTED, e.request(BLUE_02, A));
        CountDownLatch scanned = new CountDownLatch(1);
        CountDownLatch proceed = new CountDownLatch(1);
        SqliteScannerStore store = store(a);
        Scanner scanner = Scanner.open(new PausingStore(store, () -> {
            scanned.countDown();
            await(proceed);
        }), a.signer, NonceSource.secure(), ConcurrencyTest::unexpected);
        Scanner exporter = engine(a, a.signer);

        Future<Decision> scan = threads.submit(
                () -> scanner.execute(new Command.Admit(phones.venue.ticket(145))));
        await(scanned);
        Future<Decision> export =
                threads.submit(() -> exporter.execute(new Command.Export(request)));
        assertThrows(TimeoutException.class, () -> export.get(300, TimeUnit.MILLISECONDS));
        proceed.countDown();

        assertTrue(scan.get(WAIT_SECONDS, TimeUnit.SECONDS).admits());
        assertTrue(usedIn(export.get(WAIT_SECONDS, TimeUnit.SECONDS).message().orElseThrow())
                .isUsed(19));
    }

    @Test
    void competingExportsHaveOneWinner() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            try (Phones fresh = new Phones(phones.venue, directory)) {
                Bytes toE = fresh.get(E).expect(
                        Outcome.REQUESTED, fresh.get(E).request(BLUE_02, A));
                Bytes toF = fresh.get(F).expect(
                        Outcome.REQUESTED, fresh.get(F).request(BLUE_02, A));
                List<Decision> decisions = together(engines(fresh.get(A), 4), List.of(
                        new Command.Export(toE), new Command.Export(toF),
                        new Command.Export(toE), new Command.Export(toF)));
                closeEngines();

                List<Outcome> outcomes = outcomes(decisions);
                assertEquals(1, count(outcomes, Outcome.EXPORTED), outcomes.toString());
                assertEquals(1, count(outcomes, Outcome.ALREADY_EXPORTED));
                assertEquals(2, count(outcomes, Outcome.TRANSFER_PENDING));
                Set<Bytes> grants = messages(decisions);
                assertEquals(1, grants.size());
                Bytes grant = grants.iterator().next();
                assertEquals(1, count(List.of(fresh.get(E).receive(grant).outcome(),
                        fresh.get(F).receive(grant).outcome()), Outcome.IMPORTED));
            }
        }
    }

    @Test
    void repeatedImportsAndReceiptsAreStoredOnce() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            try (Phones fresh = new Phones(phones.venue, directory)) {
                Bytes grant = fresh.export(BLUE_02, A, E);
                List<Decision> imports =
                        together(engines(fresh.get(E), ENGINES), new Command.Import(grant));
                assertEquals(1, count(outcomes(imports), Outcome.IMPORTED));
                assertEquals(ENGINES - 1, count(outcomes(imports), Outcome.ALREADY_IMPORTED));
                assertEquals(1, messages(imports).size());

                Bytes receipt = messages(imports).iterator().next();
                List<Outcome> receipts = outcomes(together(
                        engines(fresh.get(A), ENGINES), new Command.Acknowledge(receipt)));
                closeEngines();
                assertEquals(1, count(receipts, Outcome.ACKNOWLEDGED));
                assertEquals(ENGINES - 1, count(receipts, Outcome.ALREADY_ACKNOWLEDGED));
                fresh.get(A).restart();
                fresh.get(E).restart();
            }
        }
    }

    @Test
    void repeatedRequestsShareOneNonce() throws Exception {
        List<Decision> requests =
                together(engines(phones.get(E), ENGINES), new Command.Request(BLUE_02, A));

        assertEquals(1, count(outcomes(requests), Outcome.REQUESTED));
        assertEquals(1, messages(requests).size());
    }

    private List<Decision> together(List<Scanner> engines, Command command) throws Exception {
        List<Command> commands = new ArrayList<>();
        engines.forEach(engine -> commands.add(command));
        return together(engines, commands);
    }

    private List<Decision> together(List<Scanner> engines, List<Command> commands)
            throws Exception {
        CyclicBarrier start = new CyclicBarrier(engines.size());
        List<Callable<Decision>> tasks = new ArrayList<>();
        for (int i = 0; i < engines.size(); i++) {
            Scanner engine = engines.get(i);
            Command command = commands.get(i);
            tasks.add(() -> {
                start.await(WAIT_SECONDS, TimeUnit.SECONDS);
                return engine.execute(command);
            });
        }
        List<Decision> decisions = new ArrayList<>();
        for (Future<Decision> done : threads.invokeAll(tasks)) {
            decisions.add(done.get());
        }
        return decisions;
    }

    private List<Scanner> engines(Phone phone, int count) throws Exception {
        List<Scanner> engines = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            engines.add(engine(phone, phone.signer));
        }
        return engines;
    }

    private Scanner engine(Phone phone, RecordSigner signer) throws Exception {
        return Scanner.open(
                store(phone), signer, NonceSource.secure(), ConcurrencyTest::unexpected);
    }

    private static void unexpected(Outcome failure, Exception cause) {
        throw new AssertionError(failure.toString(), cause);
    }

    private SqliteScannerStore store(Phone phone) throws Exception {
        SqliteScannerStore store = SqliteScannerStore.open(phone.file);
        stores.add(store);
        return store;
    }

    private void closeEngines() throws Exception {
        for (SqliteScannerStore store : stores) {
            store.close();
        }
        stores.clear();
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(WAIT_SECONDS, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private static UsedBitmap usedIn(Bytes grant) throws Exception {
        return UsedBitmap.of(GrantChain.decode(grant.toByteArray()).last().bitmap());
    }

    private static List<Outcome> outcomes(List<Decision> decisions) {
        return decisions.stream().map(Decision::outcome).toList();
    }

    private static Set<Bytes> messages(List<Decision> decisions) {
        Set<Bytes> messages = new HashSet<>();
        decisions.forEach(decision -> decision.message().ifPresent(messages::add));
        return messages;
    }

    private static long count(List<Outcome> outcomes, Outcome wanted) {
        return outcomes.stream().filter(wanted::equals).count();
    }
}
