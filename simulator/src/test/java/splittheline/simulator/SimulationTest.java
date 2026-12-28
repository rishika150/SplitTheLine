package splittheline.simulator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static splittheline.simulator.World.BLUE_01;
import static splittheline.simulator.World.BLUE_02;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import splittheline.core.TicketGroup;
import splittheline.core.scanner.CommitUncertainException;
import splittheline.core.scanner.ScannerStore;
import splittheline.core.scanner.StoreException;
import splittheline.simulator.SimulatorException.Code;
import splittheline.simulator.TraceEvent.Kind;
import splittheline.simulator.view.ObserverView;

/** The simulated world, with real engines on real database files. */
class SimulationTest {
    @TempDir Path directory;

    private World world;

    @BeforeEach
    void openEvent() throws Exception {
        world = new World(directory);
    }

    @AfterEach
    void closeEvent() {
        world.close();
        assertTrue(Files.notExists(world.directory), "a closed simulation leaves nothing behind");
    }

    @Test
    void theFixtureIsNorthLawnFest() {
        List<TicketGroup> groups = world.simulation.manifest().groups();
        assertEquals(1_000, world.simulation.manifest().ticketCount());
        assertEquals(List.of("Blue 01", "Blue 02", "Blue 03", "Blue 04", "Blue 05", "Blue 06",
                "Blue 07", "Blue 08"), groups.stream().map(TicketGroup::label).toList());
        assertEquals(List.of("A", "A", "B", "B", "C", "C", "D", "D"),
                groups.stream().map(group -> SyntheticEvent.nameOf(group.owner())).toList());
        assertTrue(groups.stream().allMatch(group -> group.size() == 125));
        assertEquals(126, groups.get(1).firstTicket());
        assertEquals(250, groups.get(1).lastTicket());
        ObserverView view = world.observer();
        assertEquals(List.of("SCANNER", "SCANNER", "SCANNER", "SCANNER", "SPARE", "SPARE"),
                view.scanners().stream().map(ObserverView.Scanner::role).toList());
        assertEquals("North Lawn Fest", view.event().name());
        // Every scanner enrolled and opened through its own engine, and wrote that down.
        assertTrue(view.scanners().stream().allMatch(
                scanner -> scanner.phase().equals("OPEN") && scanner.journalLength() == 2));
        assertEquals("VERIFIED", world.monitor());
    }

    @Test
    void everyScannerHasStorageOfItsOwn() throws Exception {
        try (Stream<Path> files = Files.list(world.directory)) {
            assertEquals(6, files.filter(file -> file.toString().endsWith(".db")).count());
        }
        List<Long> before = lengths();
        world.scan("A", 145);
        List<Long> after = lengths();
        assertEquals(before.get(0) + 1, after.get(0));
        assertEquals(before.subList(1, 6), after.subList(1, 6));
    }

    private List<Long> lengths() {
        return world.observer().scanners().stream()
                .map(ObserverView.Scanner::journalLength).toList();
    }

    @Test
    void everySimulationHasKeysAndAnEventOfItsOwn() throws Exception {
        try (World other = new World(directory)) {
            assertNotEquals(world.simulation.manifest().eventId(),
                    other.simulation.manifest().eventId());
            for (int id = 1; id <= 6; id++) {
                assertNotEquals(world.simulation.manifest().keyOf(id),
                        other.simulation.manifest().keyOf(id));
            }
            assertNotEquals(world.simulation.manifest().issuerKey(),
                    other.simulation.manifest().issuerKey());
        }
    }

    @Test
    void codesCanBeReadWithoutTheServer() {
        for (String scanner : List.of("A", "E")) {
            world.perform(new Action.Disconnect(scanner));
        }
        world.handOver(BLUE_02, "A", "E");

        assertEquals("E", world.holder(BLUE_02));
        assertEquals("SENT_CONFIRMED", world.status("A", BLUE_02));
        assertEquals(Obstacle.NOT_CONNECTED, world.obstacle(new Action.Upload("A")));
    }

    @Test
    void nobodyHoldsAGroupWhileItsGrantIsOnItsWay() {
        world.scan("A", 145);
        world.export(BLUE_02, "A", "E");

        assertNull(world.holder(BLUE_02));
        assertEquals("IN_TRANSIT", world.observer().groups().get(1).state());
        assertEquals("TRANSFER_PENDING", world.scan("A", 146));
        assertEquals("TRANSFER_PENDING", world.scan("E", 146));
        assertEquals("ADMITTED", world.scan("A", 1), "Blue 01 is not concerned");
        assertEquals("VERIFIED", world.monitor());
    }

    @Test
    void aLostGrantIsShownAgainWithTheSameBytes() {
        world.scan("A", 145);
        String grant = world.export(BLUE_02, "A", "E");
        Message original = message(grant);
        world.perform(new Action.Drop(grant));
        world.perform(new Action.Drop(grant));
        assertEquals(Message.State.MISSED, message(grant).state());
        assertNull(world.holder(BLUE_02));
        world.perform(new Action.Restart("A"));

        assertEquals("IMPORTED", world.deliver(grant));

        assertEquals(original.bytes(), message(grant).bytes());
        assertEquals("E", world.holder(BLUE_02));
        assertEquals("ALREADY_ADMITTED", world.scan("E", 145));
        assertEquals("ADMITTED", world.scan("E", 146));
    }

    @Test
    void aLostReceiptChangesNothing() {
        String grant = world.export(BLUE_02, "A", "E");
        world.deliver(grant);
        String receipt = world.newest(Message.Type.RECEIPT);
        world.perform(new Action.Drop(receipt));

        assertEquals("SENT_UNCONFIRMED", world.status("A", BLUE_02));
        assertEquals("E", world.holder(BLUE_02));
        assertEquals("TRANSFER_PENDING", world.scan("A", 146));
        // Shown again later, it is the same receipt.
        assertEquals("ACKNOWLEDGED", world.deliver(receipt));
        assertEquals("AUTHORITY_TRANSFERRED", world.scan("A", 146));
    }

    @Test
    void aDelayedMessageIsShownByItselfWhenItIsDue() {
        String grant = world.export(BLUE_02, "A", "E");
        world.perform(new Action.Delay(grant, 2));
        assertEquals(Message.State.DELAYED, message(grant).state());
        world.scan("A", 1);
        assertNull(world.holder(BLUE_02));

        world.scan("A", 2);

        assertEquals("E", world.holder(BLUE_02));
        assertEquals(List.of(Kind.SCAN_ADMITTED, Kind.MESSAGE_PRESENTED, Kind.MESSAGE_READ,
                Kind.GRANT_IMPORTED, Kind.RECEIPT_CREATED), world.lastKinds());
        assertEquals("VERIFIED", world.monitor());
    }

    @Test
    void aDueMessageIsMissedIfAScannerIsOff() {
        String grant = world.export(BLUE_02, "A", "E");
        world.perform(new Action.Delay(grant, 1));

        world.perform(new Action.PowerOff("E"));

        assertEquals(List.of(Kind.SCANNER_UNAVAILABLE, Kind.MESSAGE_NOT_SHOWN), world.lastKinds());
        world.perform(new Action.PowerOn("E"));
        assertEquals("IMPORTED", world.deliver(grant));
    }

    @Test
    void messagesMayArriveInAnyOrder() {
        String toE = world.export(BLUE_02, "A", "E");
        String toF = world.export(BLUE_01, "A", "F");

        assertEquals("IMPORTED", world.deliver(toF));
        String receiptOfF = world.newest(Message.Type.RECEIPT);
        assertEquals("IMPORTED", world.deliver(toE));
        assertEquals("ACKNOWLEDGED", world.deliver(world.newest(Message.Type.RECEIPT)));
        assertEquals("ACKNOWLEDGED", world.deliver(receiptOfF));
        assertEquals("E", world.holder(BLUE_02));
        assertEquals("F", world.holder(BLUE_01));
    }

    @Test
    void aRepeatedGrantDoesNotUndoAnAdmission() {
        String grant = world.export(BLUE_02, "A", "E");
        world.deliver(grant);
        world.scan("E", 146);

        assertEquals("ALREADY_IMPORTED", world.deliver(grant));

        assertEquals("ALREADY_ADMITTED", world.scan("E", 146));
        assertEquals(1, world.simulation.latest().messages().stream()
                .filter(message -> message.type() == Message.Type.RECEIPT).count());
        assertEquals("VERIFIED", world.monitor());
    }

    @Test
    void restartsKeepWhatWasCommittedAndNothingElse() {
        world.scan("A", 145);
        String request = world.request("E", BLUE_02, "A");
        world.deliver(request);
        world.perform(new Action.Restart("A"));
        // Having read the request was only in memory.
        assertEquals(Obstacle.REQUEST_NOT_READ,
                world.obstacle(new Action.CommitTransfer("A", request)));
        assertEquals("ALREADY_ADMITTED", world.scan("A", 145));

        world.deliver(request);
        world.perform(new Action.CommitTransfer("A", request));
        String grant = world.newest(Message.Type.GRANT);
        world.perform(new Action.Restart("A"));
        world.perform(new Action.Restart("E"));
        world.deliver(grant);
        world.scan("E", 146);
        world.perform(new Action.Restart("E"));

        assertEquals("E", world.holder(BLUE_02));
        assertEquals("ALREADY_ADMITTED", world.scan("E", 146));
        assertEquals("TRANSFER_PENDING", world.scan("A", 147));
    }

    @Test
    void aGroupGoesFromAToEToFAndNeverBack() throws Exception {
        String stale = world.request("E", BLUE_02, "F");
        world.scan("A", 126);
        String first = world.handOver(BLUE_02, "A", "E");
        world.scan("E", 127);
        world.handOver(BLUE_02, "E", "F");

        assertEquals("F", world.holder(BLUE_02));
        assertEquals("AUTHORITY_TRANSFERRED", world.scan("A", 128));
        assertEquals("AUTHORITY_TRANSFERRED", world.scan("E", 128));
        assertEquals("ALREADY_IMPORTED", world.deliver(first));
        assertEquals("AUTHORITY_TRANSFERRED", world.scan("E", 128));
        // E's old request was never read, and E no longer shows it.
        assertEquals(Obstacle.SENDER_CANNOT_SHOW, world.obstacle(new Action.Deliver(stale, null)));
        world.perform(new Action.RequestTransfer("E", BLUE_02, "F"));
        assertEquals("PRIOR_HOLDER", world.lastOutcome());
        assertEquals("ALREADY_ADMITTED", world.scan("F", 126));
        assertEquals("ALREADY_ADMITTED", world.scan("F", 127));
        assertEquals("ADMITTED", world.scan("F", 128));
        assertEquals(List.of("A", "E", "F"), world.observer().groups().get(1).path());
        assertEquals("VERIFIED", world.monitor());
    }

    @Test
    void theWrongScannerRefusesAMessage() {
        String request = world.request("E", BLUE_02, "A");
        world.deliver(request, "B");
        world.perform(new Action.CommitTransfer("B", request));
        assertEquals("NOT_FOR_THIS_DEVICE", world.lastOutcome());
        world.deliver(request);
        world.perform(new Action.CommitTransfer("A", request));
        String grant = world.newest(Message.Type.GRANT);

        assertEquals("NOT_FOR_THIS_DEVICE", world.deliver(grant, "F"));

        assertEquals(Message.State.MISSED, message(grant).state(), "E has not read it");
        assertNull(world.holder(BLUE_02));
        assertEquals("IMPORTED", world.deliver(grant));
        assertEquals("UNKNOWN_GRANT", world.deliver(world.newest(Message.Type.RECEIPT), "C"));
    }

    @Test
    void competingRequestsHaveOneWinner() {
        String fromE = world.request("E", BLUE_02, "A");
        String fromF = world.request("F", BLUE_02, "A");
        world.deliver(fromE);
        world.deliver(fromF);
        world.perform(new Action.CommitTransfer("A", fromF));
        world.perform(new Action.CommitTransfer("A", fromE));

        assertEquals("TRANSFER_PENDING", world.lastOutcome());
        world.deliver(world.newest(Message.Type.GRANT));
        assertEquals("F", world.holder(BLUE_02));
        world.perform(new Action.Close("E"));
        assertEquals("REQUEST_OUTSTANDING", world.lastOutcome());
        assertEquals(Kind.CLOSE_REFUSED, world.lastKinds().get(0));
    }

    @Test
    void aScannerThatIsOffKeepsItsGroupsAndCanComeBack() {
        world.scan("A", 145);
        world.perform(new Action.PowerOff("A"));

        assertEquals(Obstacle.SCANNER_OFF, world.obstacle(new Action.Scan("A", 1)));
        assertEquals(Obstacle.SCANNER_OFF, world.obstacle(new Action.Restart("A")));
        assertEquals("HOLDER_UNAVAILABLE", world.observer().groups().get(0).state());
        assertEquals("A", world.holder(BLUE_01), "nobody else gets the group");
        assertEquals("INSUFFICIENT_EVIDENCE", world.monitor());
        assertEquals("ADMITTED", world.scan("B", 251), "the others go on");

        world.perform(new Action.PowerOn("A"));

        assertEquals("ALREADY_ADMITTED", world.scan("A", 145));
        assertEquals("ADMITTED", world.scan("A", 146));
        assertEquals("VERIFIED", world.monitor());
    }

    @Test
    void aLostScannerNeverComesBack() throws Exception {
        String grant = world.export(BLUE_02, "A", "E");
        world.perform(new Action.Lose("A"));

        assertTrue(Files.notExists(world.directory.resolve("scanner-1.db")));
        assertEquals(Obstacle.SCANNER_LOST, world.obstacle(new Action.PowerOn("A")));
        assertEquals(Obstacle.SCANNER_LOST, world.obstacle(new Action.Lose("A")));
        // Nobody had read the grant yet, so it is gone with its sender.
        assertEquals(Obstacle.SENDER_CANNOT_SHOW, world.obstacle(new Action.Deliver(grant, null)));
        assertNull(world.holder(BLUE_02));
        assertEquals("HOLDER_UNAVAILABLE", world.observer().groups().get(0).state());
        assertEquals("ADMITTED", world.scan("B", 251));
        assertEquals("INSUFFICIENT_EVIDENCE", world.monitor());
    }

    /** Asking for something again brings back what was signed the first time, and nothing new. */
    @Test
    void theSameRequestAndTheSameGrantAreTheSameMessage() {
        String request = world.request("E", BLUE_02, "A");
        assertEquals(request, world.request("E", BLUE_02, "A"));
        assertEquals("ALREADY_REQUESTED", world.lastOutcome());
        world.deliver(request);
        world.perform(new Action.CommitTransfer("A", request));
        String grant = world.newest(Message.Type.GRANT);
        world.perform(new Action.CommitTransfer("A", request));

        assertEquals("ALREADY_EXPORTED", world.lastOutcome());
        assertEquals(List.of(Kind.GRANT_SHOWN_AGAIN), world.lastKinds());
        assertEquals(List.of(request, grant), world.simulation.latest().messages().stream()
                .map(Message::id).toList());
    }

    /** Damaged behind its back while it was off. The engine notices and the simulation shows it. */
    @Test
    void aScannerWithDamagedRecordsDoesNotStart() throws Exception {
        world.perform(new Action.PowerOff("A"));
        try (Connection connection = DriverManager.getConnection(
                        "jdbc:sqlite:" + world.directory.resolve("scanner-1.db"));
                Statement sql = connection.createStatement()) {
            sql.execute("DROP TRIGGER holdings_are_never_removed");
            sql.execute("DELETE FROM holding");
        }

        world.perform(new Action.PowerOn("A"));

        TraceEvent refusal = world.events().get(world.events().size() - 1);
        assertEquals(Kind.SCANNER_REFUSED_TO_START, refusal.kind());
        assertEquals("STATE_MISMATCH", refusal.reason());
        assertEquals(Obstacle.SCANNER_OFF, world.obstacle(new Action.Scan("A", 1)));
        assertEquals("ADMITTED", world.scan("B", 251));
        assertEquals(1, world.failures.size());
    }

    @Test
    void aSimulationThatCannotBeCreatedLeavesNothingBehind() throws Exception {
        Path place = Files.createDirectory(directory.resolve("failing"));

        assertThrows(Simulation.BrokenException.class, () -> new Simulation("failing", place,
                (run, scanner, failure, cause) -> { }, Map.of("C", store -> {
                    throw new IllegalStateException("injected");
                })));

        assertTrue(Files.notExists(place));
    }

    /** Whoever has read a code may have kept a picture of it. */
    @Test
    void aMessageThatWasReadCanBeShownWithoutItsSender() {
        String grant = world.handOver(BLUE_02, "A", "E");
        world.perform(new Action.Lose("A"));

        assertEquals("ALREADY_IMPORTED", world.deliver(grant));

        TraceEvent shown = world.events().stream().filter(event ->
                event.kind() == Kind.MESSAGE_PRESENTED).reduce((a, b) -> b).orElseThrow();
        assertEquals("EARLIER_COPY", shown.reason());
        assertFalse(shown.isSeenBy("A"));
    }

    @Test
    void impossibleActionsChangeNothing() {
        String request = world.request("E", BLUE_02, "A");
        int step = world.simulation.latest().step();
        int events = world.simulation.trace().size();
        Map<Action, Obstacle> impossible = Map.of(
                new Action.Reconnect("A"), Obstacle.ALREADY_CONNECTED,
                new Action.PowerOn("A"), Obstacle.SCANNER_RUNNING,
                new Action.CommitTransfer("A", request), Obstacle.REQUEST_NOT_READ,
                new Action.Deliver(request, "E"), Obstacle.SAME_SCANNER);
        impossible.forEach((action, obstacle) -> {
            SimulatorException refusal =
                    assertThrows(SimulatorException.class, () -> world.perform(action));
            assertEquals(Code.ACTION_NOT_POSSIBLE, refusal.code());
            assertEquals(obstacle.name(), refusal.reason());
        });
        for (Action senseless : List.of(new Action.Scan("G", 1), new Action.Scan("A", 0),
                new Action.Scan("A", 1_001), new Action.Deliver("m9", null),
                new Action.RequestTransfer("E", "Red 01", "A"), new Action.Delay(request, 0),
                new Action.Delay(request, 21))) {
            assertEquals(Code.INVALID_REQUEST, assertThrows(SimulatorException.class,
                    () -> world.perform(senseless)).code(), senseless.toString());
        }
        assertEquals(step, world.simulation.latest().step());
        assertEquals(events, world.simulation.trace().size());
    }

    /** The answer comes from a failing database, and is never shown as an admission. */
    @Test
    void failingStorageIsNeitherAnAdmissionNorARejection() throws Exception {
        FailingStore[] store = new FailingStore[1];
        try (World failing = new World(directory, Map.of("A", real -> {
            store[0] = new FailingStore(real);
            return store[0];
        }))) {
            store[0].next = new StoreException("injected");
            assertEquals("STORAGE_FAILURE", failing.scan("A", 145));
            assertEquals(List.of(Kind.SCAN_FAILED), failing.lastKinds());
            store[0].next = new CommitUncertainException("injected", null);
            assertEquals("OUTCOME_UNCERTAIN", failing.scan("A", 145));

            assertEquals(0, failing.observer().totals().admitted());
            assertEquals(2, failing.observer().totals().failed());
            assertEquals(145, failing.scanner("A").lastAdmission());
            assertEquals("ALREADY_ADMITTED", failing.scan("A", 145));
            assertEquals(2, failing.failures.size(), "the causes go to the log");
            assertEquals("VERIFIED", failing.monitor());
        }
    }

    /** Commits, and then says that it does not know, or does not commit and says so. */
    private static final class FailingStore implements ScannerStore {
        private final ScannerStore store;
        private StoreException next;

        FailingStore(ScannerStore store) {
            this.store = store;
        }

        @Override
        public <T> T write(Work<T> work) throws StoreException {
            StoreException failure = next;
            next = null;
            if (failure == null) {
                return store.write(work);
            }
            if (failure instanceof CommitUncertainException) {
                store.write(work);
            }
            throw failure;
        }

        @Override
        public <T> T read(Work<T> work) throws StoreException {
            return store.read(work);
        }
    }

    /** No event may point at a later one, and every message has its cause. */
    @Test
    void theTraceIsOrderedAndConnected() {
        world.scan("A", 145);
        String grant = world.handOver(BLUE_02, "A", "E");
        world.deliver(grant);
        List<Integer> sequences = new ArrayList<>();
        for (TraceEvent event : world.events()) {
            sequences.add(event.sequence());
            assertTrue(event.causedBy() == null || event.causedBy() < event.sequence());
            if (event.kind() == Kind.MESSAGE_READ || event.kind() == Kind.GRANT_IMPORTED
                    || event.kind() == Kind.RECEIPT_RECEIVED) {
                assertTrue(event.causedBy() != null, event.toString());
            }
        }
        assertEquals(sequences.size(), new HashSet<>(sequences).size());
        assertEquals(1, sequences.get(0));
        assertEquals(sequences.size(), sequences.get(sequences.size() - 1));
    }

    private Message message(String id) {
        return world.simulation.latest().messages().stream()
                .filter(message -> message.id().equals(id)).findFirst().orElseThrow();
    }
}
