package splittheline.verification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static splittheline.core.Venue.A;
import static splittheline.core.Venue.B;
import static splittheline.core.Venue.BLUE_01;
import static splittheline.core.Venue.BLUE_02;
import static splittheline.core.Venue.E;
import static splittheline.core.Venue.F;
import static splittheline.verification.Phones.assertUnchanged;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import splittheline.core.Bytes;
import splittheline.core.GrantChain;
import splittheline.core.JournalEntry;
import splittheline.core.SignedGrant;
import splittheline.core.UsedBitmap;
import splittheline.core.Venue;
import splittheline.core.scanner.Decision;
import splittheline.core.scanner.LocalSnapshot;
import splittheline.core.scanner.LocalSnapshot.Message;
import splittheline.core.scanner.LocalSnapshot.Status;
import splittheline.core.scanner.Outcome;

/** Honest devices, unreliable delivery. Every phone is the real engine on its own database file. */
class HandoverScenarioTest {
    @TempDir Path directory;

    private Phones phones;

    @BeforeEach
    void openVenue() throws Exception {
        phones = new Phones(Venue.northLawn(), directory);
    }

    @AfterEach
    void closeVenue() throws Exception {
        phones.close();
    }

    /** The main demonstration, step by step. */
    @Test
    void theLostReceipt() throws Exception {
        Phone a = phones.get(A);
        Phone e = phones.get(E);

        a.expect(Outcome.ADMITTED, a.admit(145));
        Decision copy = e.admit(145);
        assertEquals(Outcome.WRONG_GROUP, copy.outcome());
        assertEquals("Blue 02", copy.group().orElseThrow().label());

        Bytes grant = phones.export(BLUE_02, A, E);
        assertEquals(Outcome.TRANSFER_PENDING, a.admit(146).outcome());
        assertEquals(Outcome.TRANSFER_PENDING, e.admit(146).outcome());

        Bytes receipt = e.expect(Outcome.IMPORTED, e.receive(grant));
        // The receipt is lost here.
        assertEquals(Outcome.ALREADY_ADMITTED, e.admit(145).outcome());
        assertEquals(Outcome.ADMITTED, e.admit(146).outcome());
        assertEquals(Outcome.TRANSFER_PENDING, a.admit(146).outcome());

        a.restart();
        assertEquals(Status.SENT_UNCONFIRMED, a.status(BLUE_02));
        assertEquals(receipt, e.expect(Outcome.ALREADY_IMPORTED, e.receive(grant)));
        assertEquals(Outcome.ALREADY_ADMITTED, e.admit(146).outcome());

        assertEquals(1, a.used(BLUE_02));
        assertEquals(2, e.used(BLUE_02));
        assertEquals(List.of(145L), admittedBy(a));
        assertEquals(List.of(146L), admittedBy(e));
    }

    @Test
    void aTicketIsAdmittedOnceAtItsScanner() throws Exception {
        Phone a = phones.get(A);
        a.expect(Outcome.ADMITTED, a.admit(145));

        Decision again = assertUnchanged(a, Outcome.ALREADY_ADMITTED, () -> a.admit(145));

        assertFalse(again.admits());
        assertEquals(145, again.ticket().orElseThrow());
        assertEquals(1, a.used(BLUE_02));
    }

    @Test
    void aCopyAtAnotherScannerIsSentToItsLabel() throws Exception {
        phones.get(A).expect(Outcome.ADMITTED, phones.get(A).admit(145));

        Decision copy = assertUnchanged(
                phones.get(B), Outcome.WRONG_GROUP, () -> phones.get(B).admit(145));

        assertEquals("Blue 02", copy.group().orElseThrow().label());
    }

    @Test
    void theOtherGroupKeepsMovingDuringATransfer() throws Exception {
        Phone a = phones.get(A);
        phones.export(BLUE_02, A, E);

        a.expect(Outcome.ADMITTED, a.admit(125));
        assertEquals(Outcome.TRANSFER_PENDING, a.admit(126).outcome());
        assertEquals(Status.ACTIVE, a.status(BLUE_01));
        assertEquals(1, a.used(BLUE_01));
        assertEquals(0, a.used(BLUE_02));
    }

    @Test
    void aLostGrantLeavesNobodyActiveUntilItArrives() throws Exception {
        Phone a = phones.get(A);
        Phone e = phones.get(E);
        Bytes request = e.expect(Outcome.REQUESTED, e.request(BLUE_02, A));
        Bytes grant = a.expect(Outcome.EXPORTED, a.export(request));

        for (int restart = 0; restart < 3; restart++) {
            a.restart();
            e.restart();
            assertEquals(Outcome.TRANSFER_PENDING, a.admit(146).outcome());
            assertEquals(Outcome.TRANSFER_PENDING, e.admit(146).outcome());
            assertEquals(grant, a.expect(Outcome.ALREADY_EXPORTED, a.export(request)));
            assertEquals(List.of(new Message(Message.Type.GRANT, E, grant)),
                    a.snapshot().group(BLUE_02).orElseThrow().messages());
        }

        e.expect(Outcome.IMPORTED, e.receive(grant));
        assertEquals(Outcome.ADMITTED, e.admit(146).outcome());
    }

    @Test
    void theRecipientContinuesAfterARestart() throws Exception {
        Phone e = phones.get(E);
        phones.get(A).expect(Outcome.ADMITTED, phones.get(A).admit(145));
        Bytes grant = phones.export(BLUE_02, A, E);
        Bytes receipt = e.expect(Outcome.IMPORTED, e.receive(grant));
        e.expect(Outcome.ADMITTED, e.admit(146));

        e.restart();

        assertEquals(Status.ACTIVE, e.status(BLUE_02));
        assertEquals(146, e.snapshot().lastAdmission().orElseThrow());
        assertEquals(List.of(new Message(Message.Type.RECEIPT, A, receipt)),
                e.snapshot().group(BLUE_02).orElseThrow().messages());
        assertEquals(Outcome.ALREADY_ADMITTED, e.admit(145).outcome());
        assertEquals(Outcome.ALREADY_ADMITTED, e.admit(146).outcome());
        assertEquals(Outcome.ADMITTED, e.admit(147).outcome());
    }

    @Test
    void aRepeatedGrantDoesNotUndoNewerAdmissions() throws Exception {
        Phone e = phones.get(E);
        Bytes grant = phones.export(BLUE_02, A, E);
        Bytes receipt = e.expect(Outcome.IMPORTED, e.receive(grant));
        e.expect(Outcome.ADMITTED, e.admit(146));

        Decision again =
                assertUnchanged(e, Outcome.ALREADY_IMPORTED, () -> e.receive(grant));

        assertEquals(receipt, again.message().orElseThrow());
        assertEquals(Outcome.ALREADY_ADMITTED, e.admit(146).outcome());
    }

    @Test
    void aRepeatedGrantDoesNotReviveADeviceThatHandedOn() throws Exception {
        Phone e = phones.get(E);
        Phone f = phones.get(F);
        Bytes first = phones.export(BLUE_02, A, E);
        Bytes receipt = e.expect(Outcome.IMPORTED, e.receive(first));
        e.expect(Outcome.ADMITTED, e.admit(146));
        phones.handOver(BLUE_02, E, F);

        Decision again = assertUnchanged(e, Outcome.ALREADY_IMPORTED, () -> e.receive(first));

        assertEquals(receipt, again.message().orElseThrow());
        assertEquals(Outcome.AUTHORITY_TRANSFERRED, e.admit(147).outcome());
        assertEquals(Outcome.ALREADY_ADMITTED, e.admit(146).outcome());
        assertEquals(Outcome.ALREADY_ADMITTED, f.admit(146).outcome());
        assertEquals(Outcome.ADMITTED, f.admit(147).outcome());
        assertEquals(Status.ACTIVE, f.status(BLUE_02));
    }

    /** The same grant signed again has the same identity, so it is still a repeat. */
    @Test
    void aGrantSignedAgainIsStillTheSameGrant() throws Exception {
        Phone e = phones.get(E);
        Bytes grant = phones.export(BLUE_02, A, E);
        Bytes receipt = e.expect(Outcome.IMPORTED, e.receive(grant));
        Bytes again = Venue.bytes(() -> GrantChain.of(SignedGrant.sign(
                GrantChain.decode(grant.toByteArray()).last(), Venue.signer(A))).encoded());
        assertFalse(grant.equals(again));

        Decision decision = assertUnchanged(e, Outcome.ALREADY_IMPORTED, () -> e.receive(again));

        assertEquals(receipt, decision.message().orElseThrow());
    }

    @Test
    void usedTicketsAreInheritedAcrossTwoHops() throws Exception {
        phones.get(A).expect(Outcome.ADMITTED, phones.get(A).admit(126));
        phones.handOver(BLUE_02, A, E);
        phones.get(E).expect(Outcome.ADMITTED, phones.get(E).admit(250));
        phones.handOver(BLUE_02, E, F);
        Phone f = phones.get(F);

        assertEquals(2, f.used(BLUE_02));
        assertEquals(Outcome.ALREADY_ADMITTED, f.admit(126).outcome());
        assertEquals(Outcome.ALREADY_ADMITTED, f.admit(250).outcome());
        assertEquals(Outcome.ADMITTED, f.admit(127).outcome());
        // F admitted one ticket itself. It holds no admission records for the inherited two.
        assertEquals(List.of(127L), admittedBy(f));
    }

    /**
     * A spare that has received a group is its holder in every respect, and may hand it on once more.
     * Whatever arrives late afterwards, nobody before the last holder gets the group back.
     */
    @Test
    void aSpareHoldsAReceivedGroupAndPassesItOnFromAToEToF() throws Exception {
        Phone a = phones.get(A);
        Phone e = phones.get(E);
        Phone f = phones.get(F);
        Bytes staleFromF = f.expect(Outcome.REQUESTED, f.request(BLUE_02, A));
        Bytes staleFromE = e.expect(Outcome.REQUESTED, e.request(BLUE_02, F));
        a.expect(Outcome.ADMITTED, a.admit(126));

        Bytes toE = e.expect(Outcome.REQUESTED, e.request(BLUE_02, A));
        Bytes firstGrant = a.expect(Outcome.EXPORTED, a.export(toE));
        Bytes firstReceipt = e.expect(Outcome.IMPORTED, e.receive(firstGrant));
        assertEquals(Status.ACTIVE, e.status(BLUE_02));
        assertEquals(Outcome.ALREADY_ADMITTED, e.admit(126).outcome());
        assertEquals(Outcome.ADMITTED, e.admit(127).outcome());

        Bytes toF = f.expect(Outcome.REQUESTED, f.request(BLUE_02, E));
        Bytes secondGrant = e.expect(Outcome.EXPORTED, e.export(toF));
        Bytes secondReceipt = f.expect(Outcome.IMPORTED, f.receive(secondGrant));
        GrantChain.decode(secondGrant.toByteArray()).verifyFor(phones.venue.manifest(), F);
        assertEquals(Outcome.ADMITTED, f.admit(128).outcome());

        // Neither receipt has been delivered yet.
        refusesForGood(a, Outcome.TRANSFER_PENDING);
        refusesForGood(e, Outcome.TRANSFER_PENDING);
        assertUnchanged(a, Outcome.TRANSFER_PENDING, () -> a.export(staleFromF));
        assertUnchanged(f, Outcome.PRIOR_HOLDER, () -> f.export(staleFromE));
        assertUnchanged(e, Outcome.PRIOR_HOLDER, () -> e.request(BLUE_02, F));
        assertEquals(firstGrant, a.expect(Outcome.ALREADY_EXPORTED, a.export(toE)));
        assertEquals(secondGrant, e.expect(Outcome.ALREADY_EXPORTED, e.export(toF)));
        assertUnchanged(e, Outcome.ALREADY_IMPORTED, () -> e.receive(firstGrant));
        assertUnchanged(f, Outcome.ALREADY_IMPORTED, () -> f.receive(secondGrant));
        refusesForGood(a, Outcome.TRANSFER_PENDING);
        refusesForGood(e, Outcome.TRANSFER_PENDING);

        a.expect(Outcome.ACKNOWLEDGED, a.acknowledge(firstReceipt));
        e.expect(Outcome.ACKNOWLEDGED, e.acknowledge(secondReceipt));
        refusesForGood(a, Outcome.AUTHORITY_TRANSFERRED);
        refusesForGood(e, Outcome.AUTHORITY_TRANSFERRED);
        f.restart();
        assertEquals(Status.ACTIVE, f.status(BLUE_02));
        assertEquals(3, f.used(BLUE_02));
        assertEquals(Outcome.ADMITTED, f.admit(129).outcome());
    }

    /** Ticket 129 is still unused, so only the lack of authority can stop it. */
    private static void refusesForGood(Phone phone, Outcome expected) throws Exception {
        assertUnchanged(phone, expected, () -> phone.admit(129));
        assertUnchanged(phone, expected, () -> phone.admit(129));
        assertTrue(phone.status(BLUE_02).name().startsWith("SENT"));
    }

    @Test
    void thereIsNoThirdHop() throws Exception {
        Venue threeSpares = new Venue(UUID.randomUUID(), 1_000, 4, 3, 2);
        try (Phones more = new Phones(threeSpares, directory)) {
            more.moveBlue02ToF();
            Phone g = more.get(7);
            Bytes request = g.expect(Outcome.REQUESTED, g.request(BLUE_02, F));

            assertUnchanged(more.get(F), Outcome.TRANSFER_LIMIT_REACHED,
                    () -> more.get(F).export(request));

            assertEquals(Outcome.ADMITTED, more.get(F).admit(146).outcome());
        }
    }

    @Test
    void aGroupNeverReturnsToAPreviousHolder() throws Exception {
        phones.moveBlue02ToF();
        Phone e = phones.get(E);

        assertUnchanged(e, Outcome.PRIOR_HOLDER, () -> e.request(BLUE_02, F));
        assertUnchanged(phones.get(A), Outcome.PRIOR_HOLDER,
                () -> phones.get(A).request(BLUE_02, F));
    }

    /** E asked F early on, before the group had passed through E to F. F finds that request later. */
    @Test
    void anOldRequestCannotBringAGroupBack() throws Exception {
        Bytes early = phones.get(E).expect(Outcome.REQUESTED, phones.get(E).request(BLUE_02, F));
        phones.moveBlue02ToF();

        assertUnchanged(phones.get(F), Outcome.PRIOR_HOLDER, () -> phones.get(F).export(early));

        assertEquals(Outcome.ADMITTED, phones.get(F).admit(146).outcome());
    }

    @Test
    void repeatedAndDelayedReceiptsChangeNothing() throws Exception {
        Phone a = phones.get(A);
        Phone e = phones.get(E);
        Bytes grant = phones.export(BLUE_02, A, E);
        Bytes receipt = e.expect(Outcome.IMPORTED, e.receive(grant));
        phones.handOver(BLUE_02, E, F);
        a.restart();

        // Late, after the group has already moved on.
        a.expect(Outcome.ACKNOWLEDGED, a.acknowledge(receipt));
        assertEquals(Status.SENT_CONFIRMED, a.status(BLUE_02));
        assertUnchanged(a, Outcome.ALREADY_ACKNOWLEDGED, () -> a.acknowledge(receipt));
        assertEquals(Outcome.AUTHORITY_TRANSFERRED, a.admit(146).outcome());
        assertEquals(List.of(), a.snapshot().group(BLUE_02).orElseThrow().messages());
    }

    @Test
    void aRequestKeepsItsNonceForeverAndAcrossRestarts() throws Exception {
        Phone e = phones.get(E);
        Bytes request = e.expect(Outcome.REQUESTED, e.request(BLUE_02, A));
        e.restart();

        Decision again =
                assertUnchanged(e, Outcome.ALREADY_REQUESTED, () -> e.request(BLUE_02, A));

        assertEquals(request, again.message().orElseThrow());
        assertEquals(Status.REQUESTED, e.status(BLUE_02));
        assertTrue(e.snapshot().group(BLUE_02).orElseThrow().used().isEmpty());
    }

    /** E asked A, but the group reached F first. E can still get it from F. */
    @Test
    void aSpareMayAskTheNextHolderToo() throws Exception {
        Phone e = phones.get(E);
        Bytes stale = e.expect(Outcome.REQUESTED, e.request(BLUE_02, A));
        phones.handOver(BLUE_02, A, F);
        assertUnchanged(phones.get(A), Outcome.AUTHORITY_TRANSFERRED,
                () -> phones.get(A).export(stale));

        phones.handOver(BLUE_02, F, E);

        assertEquals(Outcome.ADMITTED, e.admit(146).outcome());
        e.expect(Outcome.CLOSED, e.finish());
    }

    @Test
    void competingExportsHaveOneWinner() throws Exception {
        Phone a = phones.get(A);
        Bytes fromE = phones.get(E).expect(Outcome.REQUESTED, phones.get(E).request(BLUE_02, A));
        Bytes fromF = phones.get(F).expect(Outcome.REQUESTED, phones.get(F).request(BLUE_02, A));
        Bytes grant = a.expect(Outcome.EXPORTED, a.export(fromE));

        assertUnchanged(a, Outcome.TRANSFER_PENDING, () -> a.export(fromF));

        assertEquals(grant, a.expect(Outcome.ALREADY_EXPORTED, a.export(fromE)));
        assertUnchanged(phones.get(F), Outcome.NOT_FOR_THIS_DEVICE,
                () -> phones.get(F).receive(grant));
    }

    @Test
    void aPartialLastGroupIsAdmittedAndHandedOver() throws Exception {
        Venue shortened = new Venue(UUID.randomUUID(), 252, 1, 5, 2);
        try (Phones few = new Phones(shortened, directory)) {
            Phone a = few.get(1);
            for (long ticket : new long[] {1, 124, 125, 126, 249, 250, 251}) {
                assertEquals(Outcome.ADMITTED, a.admit(ticket).outcome(), "ticket " + ticket);
            }
            assertEquals(3, a.used(0));
            assertEquals(3, a.used(1));
            few.handOver(2, 1, E);
            Phone e = few.get(E);
            assertEquals(Outcome.ALREADY_ADMITTED, e.admit(251).outcome());
            assertEquals(Outcome.ADMITTED, e.admit(252).outcome());
            assertEquals(UsedBitmap.empty().with(0).with(1),
                    e.snapshot().group(2).orElseThrow().used().orElseThrow());
        }
    }

    @Test
    void anotherEventsTicketIsRecognised() throws Exception {
        Bytes foreign = Venue.northLawn().ticket(145);

        Decision decision = assertUnchanged(
                phones.get(A), Outcome.WRONG_EVENT, () -> phones.get(A).scan(foreign));

        assertTrue(decision.ticket().isEmpty() && decision.group().isEmpty());
    }

    /** What the organizer will reconcile later. Each device only ever reports its own part. */
    @Test
    void theJournalRecordsEachCommittedStepOnce() throws Exception {
        phones.get(A).expect(Outcome.ADMITTED, phones.get(A).admit(145));
        Bytes grant = phones.handOver(BLUE_02, A, E);
        Phone e = phones.get(E);
        e.receive(grant);
        e.expect(Outcome.ADMITTED, e.admit(146));
        e.admit(146);

        assertEquals(List.of(JournalEntry.Kind.ENROLLED, JournalEntry.Kind.OPENED,
                JournalEntry.Kind.ADMITTED, JournalEntry.Kind.EXPORTED,
                JournalEntry.Kind.ACKNOWLEDGED), kinds(phones.get(A)));
        assertEquals(List.of(JournalEntry.Kind.ENROLLED, JournalEntry.Kind.OPENED,
                JournalEntry.Kind.REQUESTED, JournalEntry.Kind.IMPORTED,
                JournalEntry.Kind.ADMITTED), kinds(e));
        assertEquals(grant, e.journal().get(3).body());
        assertEquals(e.journal().subList(3, 5), e.scanner.journalAfter(3));
    }

    /** Nothing about E can appear in A's view before a message from E has reached A. */
    @Test
    void aSnapshotHoldsOnlyWhatReachedThatDevice() throws Exception {
        Phone a = phones.get(A);
        Phone e = phones.get(E);
        Bytes grant = phones.export(BLUE_02, A, E);
        LocalSnapshot before = a.snapshot();

        e.expect(Outcome.IMPORTED, e.receive(grant));
        e.expect(Outcome.ADMITTED, e.admit(146));

        assertEquals(before, a.snapshot());
        assertNull(phones.get(B).status(BLUE_02));
    }

    private static List<JournalEntry.Kind> kinds(Phone phone) throws Exception {
        return phone.journal().stream().map(JournalEntry::kind).toList();
    }

    private static List<Long> admittedBy(Phone phone) throws Exception {
        return phone.store.read(tx -> tx.admissions());
    }
}
