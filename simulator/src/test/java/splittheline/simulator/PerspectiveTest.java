package splittheline.simulator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static splittheline.simulator.World.BLUE_02;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import splittheline.core.Bytes;
import splittheline.core.FinalHead;
import splittheline.core.JournalEntry;
import splittheline.core.Ticket;
import splittheline.simulator.view.GroupAuthority;
import splittheline.simulator.view.LocalEntry;
import splittheline.simulator.view.ScannerView;
import splittheline.simulator.view.ServerView;

/** Who can know what. Each view is compared with what its owner has really been given. */
class PerspectiveTest {
    @TempDir Path directory;

    private World world;
    private String grant;

    /** Up to the lost receipt: A let 145 in and gave Blue 02 to E, whose receipt nobody read. */
    @BeforeEach
    void loseTheReceipt() throws Exception {
        world = new World(directory);
        world.perform(new Action.Disconnect("A"));
        world.perform(new Action.Disconnect("E"));
        world.scan("A", 145);
        world.scan("E", 145);
        grant = world.export(BLUE_02, "A", "E");
        world.deliver(grant);
        world.perform(new Action.Drop(world.newest(Message.Type.RECEIPT)));
    }

    @AfterEach
    void closeEvent() {
        world.close();
    }

    @Test
    void aOnlyKnowsThatNoReceiptHasCome() {
        ScannerView a = world.scanner("A");

        GroupAuthority blue02 = group(a, BLUE_02);
        assertEquals("SENT_UNCONFIRMED", blue02.status());
        assertEquals(List.of(145L), blue02.usedTickets());
        assertEquals(List.of("GRANT_ARRIVED", "CURRENT_HOLDER", "LATER_ADMISSIONS"),
                blue02.unknown());
        assertEquals("ACTIVE", group(a, "Blue 01").status());
        assertEquals(List.of(), other(a, "E").known());
        assertEquals(List.of(new ScannerView.Offer("GRANT", BLUE_02, "E")), a.toShow());
        assertTrue(a.answers().stream().allMatch(event -> event.scanner().equals("A")));
        assertTrue(kinds(a.answers()).contains("MESSAGE_PRESENTED"));
        assertFalse(a.toString().contains("DROPPED") || a.toString().contains("RECEIPT")
                || a.toString().contains("IMPORTED"), a.toString());
    }

    /** A shows its code in two worlds. In one E reads it, and in the other nobody does. */
    @Test
    void aSenderCannotTellWhetherItsCodeWasRead() throws Exception {
        List<ScannerView> views = new ArrayList<>();
        for (boolean read : List.of(true, false)) {
            try (World other = new World(directory)) {
                String sent = other.export(BLUE_02, "A", "E");
                other.perform(read ? new Action.Deliver(sent, null) : new Action.Drop(sent));
                assertEquals(read ? "E" : null, other.holder(BLUE_02));
                views.add(other.scanner("A"));
            }
        }
        assertEquals(withoutDigests(views.get(0)), withoutDigests(views.get(1)));
    }

    private static List<Object> withoutDigests(ScannerView view) {
        return List.of(view.groups(), view.others(), view.toShow(), view.answers(),
                view.requestsRead(), view.journal().stream().map(line ->
                        line.sequence() + " " + line.kind() + " " + line.group()).toList());
    }

    /** The strongest form of the rule: nothing that E does can be seen in A's view at all. */
    @Test
    void nothingThatHappensElsewhereChangesAView() {
        ScannerView before = world.scanner("A");
        ServerView server = world.server();

        world.scan("E", 146);
        world.scan("E", 146);
        world.scan("B", 251);
        world.perform(new Action.Restart("E"));
        world.perform(new Action.Drop(world.newest(Message.Type.RECEIPT)));
        world.perform(new Action.PowerOff("C"));

        assertEquals(before, world.scanner("A"));
        assertEquals(server.admissions(), world.server().admissions());
        assertEquals(server.transfers(), world.server().transfers());
        assertEquals(server.events(), world.server().events());
    }

    /** The person at the controls may ask what is new. The answer is a number, and no step is in the view. */
    @Test
    void whatIsNewIsCountedForWhoeverAsks() {
        int now = world.simulation.latest().step();
        world.scan("A", 146);
        world.scan("E", 146);

        assertEquals(1, world.projection().scanner(World.id("A"), now).recent());
        assertEquals(0, world.projection().scanner(World.id("A"), now + 1).recent());
        assertEquals(1, world.projection().scannerTrace(World.id("E"), now).recent());
        assertEquals(0, world.projection().server(now).recent());
        world.perform(new Action.Restart("A"));
        assertEquals(1, world.projection().scanner(World.id("A"), now).recent(),
                "it has forgotten the rest");
        assertEquals(world.scanner("A").answers(),
                world.projection().scanner(World.id("A"), now).answers());
    }

    @Test
    void eKnowsWhatTheGrantTellsIt() {
        ScannerView e = world.scanner("E");

        assertEquals("ACTIVE", group(e, BLUE_02).status());
        assertEquals(List.of(145L), group(e, BLUE_02).usedTickets());
        assertEquals(List.of(new ScannerView.Fact("GAVE_GROUP_UP", BLUE_02, "GRANT", 4)),
                other(e, "A").known());
        assertEquals(List.of(new ScannerView.Offer("RECEIPT", BLUE_02, "A")), e.toShow());
        // E showed its receipt. It has no way to tell that nobody read it.
        assertFalse(e.toString().contains("DROPPED"));
        assertNull(e.lastAdmission());
    }

    @Test
    void aReceiptProvesThatTheGrantArrivedAndNothingMore() {
        world.scan("E", 146);
        world.deliver(world.newest(Message.Type.RECEIPT));

        ScannerView a = world.scanner("A");

        assertEquals("SENT_CONFIRMED", group(a, BLUE_02).status());
        assertEquals(List.of("CURRENT_HOLDER", "LATER_ADMISSIONS"), group(a, BLUE_02).unknown());
        assertEquals(List.of(new ScannerView.Fact("RECEIVED_GROUP", BLUE_02, "RECEIPT", 5)),
                other(a, "E").known());
        assertEquals(List.of(145L), group(a, BLUE_02).usedTickets());
        // Digests are random and can contain any digits, so they are left out.
        assertFalse(withoutDigests(a).toString().contains("146"),
                "E's own admissions stay unknown");
    }

    @Test
    void refusedScansAreSeenByTheObserverAndNotWrittenDown() {
        world.scan("A", 146);

        assertEquals(List.of("145 at E WRONG_GROUP", "146 at A TRANSFER_PENDING"),
                world.observer().rejected().stream().map(scan -> scan.ticket() + " at "
                        + scan.scanner() + " " + scan.outcome()).toList());
        TraceEvent refusal = world.events().get(world.events().size() - 1);
        assertEquals(TraceEvent.Kind.SCAN_REJECTED, refusal.kind());
        assertNull(refusal.journalSequence());
        assertTrue(world.scanner("A").journal().stream()
                .noneMatch(line -> Long.valueOf(146).equals(line.ticket())));
        assertTrue(kinds(world.scanner("A").answers()).contains("SCAN_REJECTED"));

        world.perform(new Action.Restart("A"));

        assertFalse(kinds(world.scanner("A").answers()).contains("SCAN_REJECTED"),
                "a restart forgets what was not written down");
        assertFalse(kinds(world.projection().scannerTrace(World.id("A"), -1).events())
                .contains("SCAN_REJECTED"));
        assertTrue(kinds(world.projection().scannerTrace(World.id("A"), -1).events())
                .contains("SCAN_ADMITTED"));
        assertEquals(2, world.observer().rejected().size(), "the observer remembers");
    }

    @Test
    void localEventsAreNumberedWithoutGaps() {
        for (List<LocalEntry> events : List.of(world.projection().scannerTrace(World.id("A"), -1).events(),
                world.projection().scannerTrace(World.id("E"), -1).events(), world.server().events())) {
            for (int i = 0; i < events.size(); i++) {
                assertEquals(i + 1, events.get(i).sequence());
                assertTrue(events.get(i).causedBy() == null || events.get(i).causedBy() <= i);
            }
        }
    }

    @Test
    void theServerKnowsOnlyTheManifestUntilSomethingIsUploaded() {
        ServerView server = world.server();

        assertEquals(List.of(), server.admissions());
        assertEquals(List.of(), server.transfers());
        assertTrue(server.evidence().stream().allMatch(evidence ->
                evidence.state().equals("NONE") && evidence.entries() == 0));
        assertEquals("A", server.event().groups().get(1).firstOwner());
        assertEquals(new ServerView.Coverage(false, List.of("A", "B", "C", "D", "E", "F")),
                server.coverage());
        assertFalse(evidence(server, "A").reachable());
        assertTrue(evidence(server, "B").reachable());
        assertEquals("INCOMPLETE", server.reconciliation());
        assertFalse(server.toString().contains("145"));
    }

    @Test
    void partialEvidenceIsNotMoreThanItIs() {
        world.scan("E", 146);
        world.perform(new Action.Reconnect("E"));
        world.perform(new Action.Upload("E"));

        ServerView partial = world.server();
        assertEquals("PARTIAL", evidence(partial, "E").state());
        assertEquals(5, evidence(partial, "E").entries());
        assertEquals(List.of(new ServerView.Admission(146, BLUE_02, "E")), partial.admissions());
        assertEquals(List.of(new ServerView.Transfer(BLUE_02, "A", "E", List.of("E"))),
                partial.transfers());
        assertFalse(partial.coverage().complete());

        world.perform(new Action.Close("E"));
        world.perform(new Action.Upload("E"));
        assertEquals("FINAL", evidence(world.server(), "E").state());
        world.perform(new Action.Reconnect("A"));
        world.perform(new Action.Upload("A"));
        world.perform(new Action.Upload("A"));

        ServerView both = world.server();
        assertEquals("PARTIAL", evidence(both, "A").state());
        assertEquals(List.of(new ServerView.Admission(145, BLUE_02, "A"),
                new ServerView.Admission(146, BLUE_02, "E")), both.admissions());
        assertEquals(List.of("A", "E"), both.transfers().get(0).reportedBy());
        assertEquals(1, both.transfers().size());
        assertEquals(List.of("A", "B", "C", "D", "F"), both.coverage().missing());
        assertEquals(List.of(), both.conflictingTickets());
        assertEquals("INCOMPLETE", both.reconciliation());
    }

    /** E before A, the same thing sent again, and an end that is missing at first. */
    @Test
    void lateJournalsTurnFromIncompleteToReconciled() {
        world.scan("E", 146);
        for (String scanner : List.of("A", "E")) {
            world.perform(new Action.Reconnect(scanner));
        }
        world.perform(new Action.Upload("E"));
        for (String scanner : List.of("E", "B", "C", "D", "F", "A")) {
            world.perform(new Action.Close(scanner));
            world.perform(new Action.Upload(scanner));
            world.perform(new Action.Upload(scanner));
            assertEquals(scanner.equals("A") ? "RECONCILED" : "INCOMPLETE",
                    world.server().reconciliation(), "after " + scanner);
        }
        assertEquals(2, world.server().admissions().size());
    }

    /** What a lost scanner knew can never arrive. The others being complete does not hide that. */
    @Test
    void aLostScannerKeepsTheEventIncomplete() {
        world.perform(new Action.Lose("E"));
        world.perform(new Action.Reconnect("A"));
        for (String scanner : List.of("A", "B", "C", "D", "F")) {
            world.perform(new Action.Close(scanner));
            world.perform(new Action.Upload(scanner));
        }
        assertEquals(List.of("E"), world.server().coverage().missing());
        assertEquals("INCOMPLETE", world.server().reconciliation());
    }

    @Test
    void theServerChecksWhatItIsSent() throws Exception {
        EvidenceInbox inbox = new EvidenceInbox(world.simulation.manifest());
        List<JournalEntry> journal = world.simulation.journal(1, 4);
        assertEquals(4, inbox.with(1, journal, Optional.empty()).from(1).entries().size());

        List<JournalEntry> gap = List.of(journal.get(0), journal.get(2));
        List<JournalEntry> changed = new ArrayList<>(journal);
        JournalEntry admission = journal.get(2);
        changed.set(2, new JournalEntry(admission.sequence(), admission.previousDigest(),
                admission.kind(), admission.operationId(), Bytes.of(new byte[] {0, 0, 0, 1}),
                admission.digest()));
        for (List<JournalEntry> bad : List.of(gap, changed)) {
            assertThrows(EvidenceInbox.RejectedException.class,
                    () -> inbox.with(1, bad, Optional.empty()));
        }
        assertThrows(EvidenceInbox.RejectedException.class,
                () -> inbox.with(2, journal, Optional.empty()), "another scanner's journal");
        assertThrows(EvidenceInbox.RejectedException.class,
                () -> inbox.with(1, journal, Optional.of(world.simulation.latest().scanners()
                        .get(1).snapshot().journalHead())), "not a signed final head");
        // An entry with a proper chain and a body that nobody has signed.
        JournalEntry forged = JournalEntry.after(journal.get(3), world.simulation.manifest(), 1,
                JournalEntry.Kind.IMPORTED, new byte[32], journal.get(3).body().toByteArray());
        byte[] damaged = journal.get(3).body().toByteArray();
        damaged[damaged.length - 1] ^= 1;
        JournalEntry unsigned = JournalEntry.after(journal.get(2), world.simulation.manifest(), 1,
                JournalEntry.Kind.EXPORTED, new byte[32], damaged);
        assertTrue(forged.follows(journal.get(3), world.simulation.manifest(), 1));
        assertThrows(EvidenceInbox.RejectedException.class, () -> inbox
                .with(1, journal.subList(0, 3), Optional.empty())
                .with(1, List.of(unsigned), Optional.empty()));
    }

    /**
     * Two journals that are intact and contradict each other, as only a dishonest or copied scanner
     * could leave them. Both are kept, and neither is believed over the other.
     */
    @Test
    void conflictingJournalsAreBothKeptAndPointedOut() throws Exception {
        EvidenceInbox inbox = new EvidenceInbox(world.simulation.manifest())
                .with(1, admitting(1, 145), Optional.empty())
                .with(2, admitting(2, 145, 251), Optional.empty());
        StepRecord now = world.simulation.latest();
        StepRecord made = new StepRecord(now.step(), now.action(), now.lastEvent(),
                now.scanners(), now.messages(), now.forged(), now.paths(), inbox,
                now.report());

        ServerView server = new Projection(world.simulation, made).server();

        assertEquals(List.of(new ServerView.Admission(145, BLUE_02, "A"),
                new ServerView.Admission(145, BLUE_02, "B"),
                new ServerView.Admission(251, "Blue 03", "B")), server.admissions());
        assertEquals(List.of(145L), server.conflictingTickets());
        assertEquals("CONTRADICTORY", server.reconciliation());
        assertFalse(server.coverage().complete());
    }

    /** A journal with a proper chain, made without any scanner. */
    private List<JournalEntry> admitting(int device, long... tickets) {
        List<JournalEntry> journal = new ArrayList<>();
        journal.add(JournalEntry.after(null, world.simulation.manifest(), device,
                JournalEntry.Kind.ENROLLED, world.simulation.manifest().digest(), new byte[0]));
        for (long ticket : tickets) {
            journal.add(JournalEntry.after(journal.get(journal.size() - 1),
                    world.simulation.manifest(), device, JournalEntry.Kind.ADMITTED,
                    Ticket.idOf(world.simulation.manifest(), ticket),
                    ByteBuffer.allocate(Integer.BYTES).putInt((int) ticket).array()));
        }
        return journal;
    }

    /** The signature is genuine every time. What it is about is not what was sent. */
    @Test
    void aSignedEndOnlyFitsItsOwnJournal() throws Exception {
        SyntheticEvent event = new SyntheticEvent();
        JournalEntry first = JournalEntry.after(null, event.manifest(), 1,
                JournalEntry.Kind.ENROLLED, event.manifest().digest(), new byte[0]);
        JournalEntry last = JournalEntry.after(first, event.manifest(), 1,
                JournalEntry.Kind.CLOSED, event.manifest().digest(), new byte[0]);
        JournalEntry misnumbered = new JournalEntry(99, last.previousDigest(), last.kind(),
                last.operationId(), last.body(), last.digest());
        EvidenceInbox inbox = new EvidenceInbox(event.manifest());

        assertTrue(inbox.with(1, List.of(first, last), head(event, last, 1))
                .from(1).finalHead().isPresent());

        assertThrows(EvidenceInbox.RejectedException.class,
                () -> inbox.with(1, List.of(first), head(event, last, 1)), "the end is missing");
        assertThrows(EvidenceInbox.RejectedException.class,
                () -> inbox.with(1, List.of(first, last), head(event, misnumbered, 1)));
        assertThrows(EvidenceInbox.RejectedException.class,
                () -> inbox.with(1, List.of(first, last), head(event, last, 2)));
        assertThrows(EvidenceInbox.RejectedException.class,
                () -> inbox.with(1, List.of(), head(event, last, 1)));
    }

    private static Optional<Bytes> head(SyntheticEvent event, JournalEntry last, int device)
            throws Exception {
        return Optional.of(Bytes.of(FinalHead.create(
                event.manifest(), device, last, event.signerOf(device)).encoded()));
    }

    @Test
    void aScannerThatIsOffShowsWhatItKnewLast() {
        world.perform(new Action.PowerOff("E"));

        ScannerView e = world.scanner("E");

        assertFalse(e.available());
        assertEquals("ACTIVE", group(e, BLUE_02).status());
        assertEquals(List.of(), e.toShow());
        assertEquals(List.of(), e.answers());
        assertEquals(4, e.journal().size());
    }

    private static GroupAuthority group(ScannerView view, String label) {
        return view.groups().stream().filter(group -> group.label().equals(label))
                .findFirst().orElseThrow();
    }

    private static ScannerView.Other other(ScannerView view, String name) {
        return view.others().stream().filter(other -> other.name().equals(name))
                .findFirst().orElseThrow();
    }

    private static ServerView.Evidence evidence(ServerView view, String name) {
        return view.evidence().stream().filter(evidence -> evidence.scanner().equals(name))
                .findFirst().orElseThrow();
    }

    private static List<String> kinds(List<LocalEntry> events) {
        return events.stream().map(LocalEntry::kind).toList();
    }
}
