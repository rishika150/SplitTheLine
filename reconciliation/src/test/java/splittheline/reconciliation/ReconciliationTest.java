package splittheline.reconciliation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static splittheline.core.Venue.A;
import static splittheline.core.Venue.B;
import static splittheline.core.Venue.BLUE_01;
import static splittheline.core.Venue.BLUE_02;
import static splittheline.core.Venue.E;
import static splittheline.core.Venue.F;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Random;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import splittheline.core.Bytes;
import splittheline.core.FinalHead;
import splittheline.core.Grant;
import splittheline.core.GrantChain;
import splittheline.core.JournalEntry;
import splittheline.core.Receipt;
import splittheline.core.SignedGrant;
import splittheline.core.Venue;
import splittheline.core.scanner.Command;
import splittheline.core.scanner.Outcome;
import splittheline.reconciliation.Incident.Kind;
import splittheline.reconciliation.Report.Journal;
import splittheline.reconciliation.Report.LaneState;
import splittheline.reconciliation.Report.Range;
import splittheline.reconciliation.Report.Status;

class ReconciliationTest {
    @TempDir Path directory;

    private Field field;

    @BeforeEach
    void openTheDoors() throws Exception {
        field = new Field(Venue.northLawn(), directory);
    }

    @AfterEach
    void goHome() throws Exception {
        field.close();
    }

    /** A admits 145 and hands over, E admits 146 and hands over, F admits 147. */
    private void moveBlue02ToF() {
        field.admit(A, 145);
        field.handOver(BLUE_02, A, E);
        field.admit(E, 146);
        field.handOver(BLUE_02, E, F);
        field.admit(F, 147);
        field.admit(A, 1);
    }

    // S09

    @Test
    void aCompleteEventAddsUp() {
        moveBlue02ToF();
        field.closeAll();
        Report report = field.report();

        assertEquals(List.of(), report.incidents());
        assertEquals(Status.RECONCILED, report.status());
        assertEquals(new Report.Totals(1_000, 4, 0, 0), report.totals());
        Report.Lane lane = report.lanes().get((int) BLUE_02);
        assertEquals(LaneState.FINISHED, lane.state());
        assertEquals(F, lane.holder());
        assertEquals(3, lane.admitted());
        assertEquals(2, lane.usedAtHandover().orElseThrow());
        assertEquals(List.of("1>5 1 used", "5>6 2 used"), lane.transfers().stream()
                .map(t -> t.from() + ">" + t.to() + " " + t.used() + " used").toList());
    }

    @Test
    void theSpareUploadsBeforeTheFirstOwner() {
        moveBlue02ToF();
        field.closeAll();
        Map<Integer, DeviceEvidence> received = new HashMap<>();

        assertEquals(Status.INCOMPLETE, field.report(received).status());
        assertEquals(6, field.report(received).incidents().size());

        received.put(E, field.phone(E).evidence());
        Report afterE = field.report(received);
        assertEquals(Status.INCOMPLETE, afterE.status());
        // E's grant says that 145 was used, and nobody has said yet who let it in.
        Incident unknown = Field.only(afterE, Kind.UNEXPLAINED_USE);
        assertEquals(List.of(145L), unknown.facts());
        assertEquals(1, afterE.totals().unexplained());
        assertEquals(1, afterE.totals().admitted());

        received.put(F, field.phone(F).evidence());
        received.put(A, field.phone(A).evidence());
        Report afterA = field.report(received);
        assertEquals(0, afterA.totals().unexplained());
        assertEquals(LaneState.FINISHED, afterA.lanes().get((int) BLUE_02).state());
        assertEquals(Status.INCOMPLETE, afterA.status());
        assertEquals(List.of("NO_JOURNAL:phone-2", "NO_JOURNAL:phone-3", "NO_JOURNAL:phone-4"),
                Field.keys(afterA));

        for (int device : new int[] {4, 2, 3}) {
            assertEquals(Status.INCOMPLETE, field.report(received).status());
            received.put(device, field.phone(device).evidence());
        }
        assertEquals(Status.RECONCILED, field.report(received).status());
    }

    @Test
    void aMissingSequenceIsNamedUntilItArrives() {
        moveBlue02ToF();
        field.closeAll();
        DeviceEvidence full = field.phone(E).evidence();

        Report gap = field.report(field.with(E, Field.without(full, 3, 4)));
        assertEquals(Status.INCOMPLETE, gap.status());
        Report.Device device = gap.devices().get(E - 1);
        assertEquals(Journal.GAPS, device.journal());
        assertEquals(List.of(new Range(3, 4)), device.missing());
        assertEquals(2, device.unbrokenTo());
        assertEquals(List.of("MISSING_ENTRIES:phone-5"), Field.keys(gap));
        assertEquals(List.of(3L, 4L), Field.only(gap, Kind.MISSING_ENTRIES).facts());

        // The end is signed, so a phone cannot leave its last entries out unnoticed.
        long end = full.entries().size();
        Report cut = field.report(field.with(E, Field.without(full, end, end)));
        assertEquals(List.of(new Range(end, end)), cut.devices().get(E - 1).missing());
        assertEquals(Status.INCOMPLETE, cut.status());

        assertEquals(Status.RECONCILED, field.report(field.with(E, full)).status());
    }

    @Test
    void repeatedAndReorderedEvidenceChangesNothing() {
        moveBlue02ToF();
        field.closeAll();
        Report expected = field.report();
        Random random = new Random(9);
        for (int i = 0; i < 20; i++) {
            Map<Integer, DeviceEvidence> shuffled = new HashMap<>();
            field.evidence().forEach((device, evidence) -> {
                List<JournalEntry> entries = new ArrayList<>(
                        Field.both(evidence, evidence).entries());
                Collections.shuffle(entries, random);
                shuffled.put(device, new DeviceEvidence(entries,
                        Field.both(evidence, evidence).finalHeads()));
            });
            assertEquals(expected, field.report(shuffled));
        }
    }

    // Closing

    @Test
    void anEventIsNotFinishedWhileAPhoneIsOpen() {
        field.admit(A, 145);
        for (int device = 2; device <= F; device++) {
            field.close(device);
        }
        Report report = field.report();

        assertEquals(Status.INCOMPLETE, report.status());
        assertEquals(List.of("NOT_CLOSED:phone-1"), Field.keys(report));
        assertEquals(LaneState.HOLDER_OPEN, report.lanes().get((int) BLUE_01).state());
        assertEquals(LaneState.FINISHED, report.lanes().get(2).state());
        // Without its end nobody can say whether something came after the last entry.
        assertEquals(Journal.OPEN, report.devices().get(0).journal());
        assertEquals(OptionalLong.empty(), report.devices().get(0).signedEnd());
    }

    @Test
    void aLostGrantKeepsItsLaneOpenUntilItArrives() {
        field.admit(A, 145);
        Bytes grant = field.release(A, field.ask(E, BLUE_02, A));
        for (int device : new int[] {A, B, 3, 4, F}) {
            assertEquals(Outcome.CLOSED, field.close(device));
        }
        assertEquals(Outcome.REQUEST_OUTSTANDING, field.close(E));

        Report lost = field.report();
        assertEquals(LaneState.IN_TRANSIT, lost.lanes().get((int) BLUE_02).state());
        assertEquals(List.of("NOT_CLOSED:phone-5", "HANDOVER_NOT_RECEIVED:lane-1",
                "OPEN_REQUEST:phone-5:lane-1"), Field.keys(lost));
        assertEquals(List.of((long) A, 0L), Field.only(lost, Kind.OPEN_REQUEST).facts());
        assertEquals(Status.INCOMPLETE, lost.status());

        field.take(E, grant);
        field.close(E);
        assertEquals(Status.RECONCILED, field.report().status());
    }

    /**
     * Two spares ask each other, and a third phone has the lane. Waiting for each of them to close first
     * would never end. The lane is finished once its holder has closed, and what they asked is settled
     * by that. They still cannot close, so the event stays incomplete.
     */
    @Test
    void aLaneIsSettledByItsHolderAndNotByEveryRequest() {
        field.ask(E, BLUE_02, F);
        field.ask(F, BLUE_02, E);
        field.ask(E, BLUE_02, A);
        for (int device : new int[] {B, 3, 4}) {
            field.close(device);
        }
        Report before = field.report();
        assertEquals(List.of(0L, 0L), openRequests(before));

        field.close(A);
        Report after = field.report();
        assertEquals(LaneState.FINISHED, after.lanes().get((int) BLUE_02).state());
        assertEquals(List.of(1L, 1L), openRequests(after));
        assertEquals(Outcome.REQUEST_OUTSTANDING, field.close(E));
        assertEquals(Outcome.REQUEST_OUTSTANDING, field.close(F));
        assertEquals(Status.INCOMPLETE, after.status());
        assertEquals(List.of(BLUE_02), after.devices().get(E - 1).waitingFor());
    }

    private static List<Long> openRequests(Report report) {
        return report.incidents().stream().filter(i -> i.kind() == Kind.OPEN_REQUEST)
                .map(i -> i.facts().get(1)).toList();
    }

    /** If a path ends in a grant that was not read, other spares are not settled either. */
    @Test
    void otherSparesWaitForTheRecipientOfALostGrant() {
        field.ask(F, BLUE_02, A);
        Bytes grant = field.release(A, field.ask(E, BLUE_02, A));
        field.close(A);
        assertEquals(List.of(0L, 0L), openRequests(field.report()));

        field.take(E, grant);
        assertEquals(List.of(0L), openRequests(field.report()));
        field.close(E);
        assertEquals(List.of(1L), openRequests(field.report()));
    }

    @Test
    void aReceiptShowsThatALaneArrivedEvenIfThePhoneIsLost() {
        field.admit(A, 145);
        field.handOver(BLUE_02, A, E);
        field.close(A);
        Map<Integer, DeviceEvidence> evidence = field.evidence();
        evidence.remove(E);
        Report report = field.report(evidence);

        Report.Transfer transfer = report.lanes().get((int) BLUE_02).transfers().get(0);
        assertTrue(transfer.released() && transfer.received() && transfer.confirmed());
        assertEquals(LaneState.HOLDER_OPEN, report.lanes().get((int) BLUE_02).state());
        assertFalse(Field.keys(report).stream().anyMatch(key -> key.startsWith("HANDOVER")));
    }

    // S12

    /** A phone is restored from a backup, and both of them go on. No single phone could notice it. */
    @Test
    void twoHistoriesOfOnePhoneAreBothKeptAndPreventACleanResult() throws Exception {
        field.admit(A, 145);
        Field.Phone copy = field.phone(A).copy();
        field.admit(A, 146);
        field.admit(A, 147);
        assertEquals(Outcome.ADMITTED, copy.run(new Command.Admit(field.venue.ticket(148))).outcome());
        assertEquals(Outcome.ADMITTED, copy.run(new Command.Admit(field.venue.ticket(146))).outcome());
        copy.run(new Command.Close());
        field.closeAll();

        // Each of them alone adds up.
        assertEquals(Status.RECONCILED, field.report().status());
        assertEquals(Status.RECONCILED, field.report(field.with(A, copy.evidence())).status());

        Report both = field.report(field.with(A,
                Field.both(field.phone(A).evidence(), copy.evidence())));
        assertEquals(Status.CONTRADICTORY, both.status());
        Incident fork = Field.only(both, Kind.FORKED_JOURNAL);
        assertEquals(List.of(4L), fork.facts());
        assertTrue(fork.evidence().size() >= 6);
        assertEquals(Journal.CONFLICTING, both.devices().get(0).journal());
        // 146 went in twice. That is found although one phone says both.
        assertEquals(OptionalLong.of(146), Field.only(both, Kind.DUPLICATE_ADMISSION).ticket());
        assertEquals(4, both.totals().admitted());
        assertEquals(1, both.totals().admittedAgain());
        assertEquals(LaneState.CONFLICTING, both.lanes().get((int) BLUE_01).state());
    }

    /**
     * A limit, and not a wish. If the restored phone does exactly the same as the original did, both write
     * the same entry, and nothing distinguishes it from one entry that was handed in twice.
     */
    @Test
    void theSameActionAfterARestoreCannotBeNoticed() throws Exception {
        Field.Phone copy = field.phone(A).copy();
        assertEquals(Outcome.ADMITTED, field.admit(A, 145));
        assertEquals(Outcome.ADMITTED, copy.run(new Command.Admit(field.venue.ticket(145))).outcome());
        field.closeAll();

        Report report = field.report(field.with(A, Field.both(
                field.phone(A).evidence(), copy.evidence())));

        assertEquals(Status.RECONCILED, report.status());
        assertEquals(0, report.totals().admittedAgain());
    }

    /** The copy gives the lane to F after the original has given it to E. Both can admit from then on. */
    @Test
    void oneLaneGivenToTwoPhonesIsConflictingAuthority() throws Exception {
        Bytes toE = field.ask(E, BLUE_02, A);
        Bytes toF = field.ask(F, BLUE_02, A);
        Field.Phone copy = field.phone(A).copy();
        field.take(E, field.release(A, toE));
        field.take(F, copy.run(new Command.Export(toF)).message().orElseThrow());
        assertEquals(Outcome.ADMITTED, field.admit(E, 145));
        assertEquals(Outcome.ADMITTED, field.admit(F, 145));
        field.closeAll();

        // Only the original's journal is here. What E and F hold is enough to show the rest.
        Report report = field.report();
        assertEquals(Status.CONTRADICTORY, report.status());
        Incident grants = Field.only(report, Kind.CONFLICTING_GRANTS);
        assertEquals(A, grants.device().orElseThrow());
        assertEquals(List.of((long) E, (long) F), grants.facts().stream().sorted().toList());
        assertTrue(grants.evidence().stream().anyMatch(ref -> ref.device() == E)
                && grants.evidence().stream().anyMatch(ref -> ref.device() == F));
        Incident twice = Field.only(report, Kind.DUPLICATE_ADMISSION);
        assertEquals(List.of(E, F), twice.evidence().stream().map(EvidenceRef::device).toList());
    }

    @Test
    void aSecondSignedEndIsAConflict() throws Exception {
        Field.Phone copy = field.phone(A).copy();
        copy.run(new Command.Close());
        field.admit(A, 1);
        field.closeAll();
        FinalHead other = copy.finalHead().orElseThrow();

        Report report = field.report(field.with(A, new DeviceEvidence(field.phone(A).journal(),
                List.of(field.phone(A).finalHead().orElseThrow(), other))));

        assertEquals(List.of(3L, 4L), Field.only(report, Kind.CONFLICTING_END).facts());
        assertEquals(Status.CONTRADICTORY, report.status());
    }

    @Test
    void entriesThatNoPhoneCouldHaveWrittenAreNamed() throws Exception {
        field.closeAll();
        List<JournalEntry> journal = new ArrayList<>(field.phone(A).journal());
        JournalEntry closed = journal.remove(journal.size() - 1);
        JournalEntry last = journal.get(journal.size() - 1);
        // Ticket 300 is of a lane that A has never had.
        JournalEntry admission = JournalEntry.after(last, field.manifest(), A,
                JournalEntry.Kind.ADMITTED,
                splittheline.core.Ticket.idOf(field.manifest(), 300), new byte[] {0, 0, 1, 44});
        JournalEntry end = JournalEntry.after(admission, field.manifest(), A, closed.kind(),
                closed.operationId().toByteArray(), new byte[0]);
        journal.addAll(List.of(admission, end));
        Report report = field.report(field.with(A, new DeviceEvidence(journal, List.of(
                FinalHead.create(field.manifest(), A, end, Venue.signer(A))))));

        assertEquals(List.of(3L), Field.only(report, Kind.IMPOSSIBLE_ENTRY).facts());
        assertEquals(Status.CONTRADICTORY, report.status());
        // The person did go in, so it still counts.
        assertEquals(1, report.totals().admitted());
    }

    /** A phone that has been tampered with hands a lane on and keeps quiet about a used ticket. */
    @Test
    void ticketsThatWereForgottenInAHandoverAreFound() throws Exception {
        field.admit(A, 145);
        Bytes request = field.ask(E, BLUE_02, A);
        byte[] nonce = splittheline.core.TransferRequest.decode(request.toByteArray()).nonce();
        Grant grant = Grant.create(field.manifest().digest(), BLUE_02, 1, A, E, nonce,
                new byte[Grant.DIGEST_SIZE], new byte[Grant.BITMAP_SIZE]);
        field.take(E, Bytes.of(GrantChain.of(SignedGrant.sign(grant, Venue.signer(A))).encoded()));
        assertEquals(Outcome.ADMITTED, field.admit(E, 145));
        field.closeAll();
        Report report = field.report();

        assertEquals(List.of(145L), Field.only(report, Kind.USED_TICKETS_LOST).facts());
        assertEquals(145, Field.only(report, Kind.DUPLICATE_ADMISSION).ticket().orElseThrow());
        // A closed with a complete journal that says nothing about the handover it has signed.
        assertEquals(List.of((long) E), Field.only(report, Kind.HANDOVER_NOT_RECORDED).facts());
    }

    @Test
    void aReceiptWithoutTheLaneIsAConflict() throws Exception {
        Bytes grant = field.release(A, field.ask(E, BLUE_02, A));
        Field.Phone before = field.phone(E).copy();
        field.confirm(A, Bytes.of(Receipt.create(
                GrantChain.decode(grant.toByteArray()).last(), Venue.signer(E)).encoded()));
        // E signs a receipt and then an end that does not know of it. An honest phone cannot do that.
        List<JournalEntry> journal = before.journal().subList(0, 2);
        JournalEntry end = JournalEntry.after(journal.get(1), field.manifest(), E,
                JournalEntry.Kind.CLOSED, field.manifest().digest(), new byte[0]);
        List<JournalEntry> closed = new ArrayList<>(journal);
        closed.add(end);
        Report report = field.report(field.with(E, new DeviceEvidence(closed,
                List.of(FinalHead.create(field.manifest(), E, end, Venue.signer(E))))));

        assertEquals(List.of((long) A), Field.only(report, Kind.RECEIPT_WITHOUT_IMPORT).facts());
        assertNotEquals(Status.RECONCILED, report.status());
    }

    /** An incident keeps its name while more evidence for it arrives, so that people can follow it. */
    @Test
    void incidentsKeepTheirNames() {
        moveBlue02ToF();
        Map<Integer, DeviceEvidence> evidence = field.evidence();
        String key = "MISSING_ENTRIES:phone-5";
        DeviceEvidence full = field.phone(E).evidence();
        evidence.put(E, Field.without(full, 3, 5));
        assertTrue(Field.keys(field.report(evidence)).contains(key));
        evidence.put(E, Field.without(full, 4, 5));
        assertTrue(Field.keys(field.report(evidence)).contains(key));
    }
}
