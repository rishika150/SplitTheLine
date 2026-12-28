package splittheline.verification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import splittheline.core.Bytes;
import splittheline.core.EventStart;
import splittheline.core.FinalHead;
import splittheline.core.JournalEntry;
import splittheline.core.SignedManifest;
import splittheline.core.Venue;
import splittheline.core.scanner.Command;
import splittheline.core.scanner.LocalSnapshot.Status;
import splittheline.core.scanner.Outcome;
import splittheline.core.scanner.Phase;
import splittheline.core.scanner.RecoveryException;

/** Enrolling, opening and closing, and what each has to do with groups on the move. */
class LifecycleTest {
    @TempDir Path directory;

    private final Venue venue = Venue.northLawn();
    private Phones phones;

    @BeforeEach
    void openVenue() throws Exception {
        phones = new Phones(venue, directory);
    }

    @AfterEach
    void closeVenue() throws Exception {
        phones.close();
    }

    @Test
    void theSameManifestNeverResetsAnything() throws Exception {
        Phone a = phones.get(A);
        a.expect(Outcome.ADMITTED, a.admit(1));
        a.expect(Outcome.ADMITTED, a.admit(145));
        phones.handOver(BLUE_02, A, E);

        // Signing it again gives different bytes, but it is still the same manifest.
        assertUnchanged(a, Outcome.ALREADY_ENROLLED, a::enroll);
        assertUnchanged(a, Outcome.ALREADY_OPEN, a::start);

        assertEquals(Outcome.ALREADY_ADMITTED, a.admit(1).outcome());
        assertEquals(Status.SENT_CONFIRMED, a.status(BLUE_02));
        assertEquals(1, a.used(BLUE_01));
    }

    @Test
    void aStoreBelongsToOneDeviceAtOneEvent() throws Exception {
        Phone a = phones.get(A);
        Venue other = Venue.northLawn();

        assertUnchanged(a, Outcome.OTHER_ENROLLMENT, () -> a.enroll(
                other.signedManifest().toByteArray(), Venue.issuerKey(), A, Venue.keyOf(A)));
        assertUnchanged(a, Outcome.OTHER_ENROLLMENT, () -> a.enroll(
                venue.signedManifest().toByteArray(), Venue.issuerKey(), B, Venue.keyOf(B)));
    }

    @Test
    void enrollmentNeedsATrustedManifestAndTheRightKey() throws Exception {
        byte[] forged = SignedManifest.sign(venue.manifest(), Venue.signer(B)).encoded();
        byte[] manifest = venue.signedManifest().toByteArray();
        try (Phone phone = new Phone(venue, A, directory)) {
            assertEquals(Outcome.INVALID_MANIFEST, phone.enroll(forged,
                    Venue.issuerKey(), A, Venue.keyOf(A)).outcome());
            assertEquals(Outcome.INVALID_MANIFEST, phone.enroll(manifest,
                    Venue.keyOf(B), A, Venue.keyOf(A)).outcome());
            assertEquals(Outcome.NOT_ENROLLED, phone.enroll(manifest,
                    Venue.issuerKey(), A, Venue.keyOf(B)).outcome());
            assertEquals(Outcome.NOT_ENROLLED, phone.enroll(manifest,
                    Venue.issuerKey(), 9, Venue.keyOf(A)).outcome());

            assertEquals(RecoveryException.Problem.NOT_ENROLLED,
                    assertThrows(RecoveryException.class, phone::restart).problem());
        }
    }

    @Test
    void nothingHappensBeforeTheEventOpens() throws Exception {
        Bytes request = phones.get(E).expect(Outcome.REQUESTED, phones.get(E).request(BLUE_02, A));
        try (Phone a = new Phone(venue, A, directory); Phone f = new Phone(venue, F, directory)) {
            for (Phone phone : List.of(a, f)) {
                phone.expect(Outcome.ENROLLED, phone.enroll());
                phone.restart();
            }
            assertEquals(Phase.READY, a.snapshot().phase());
            assertUnchanged(a, Outcome.EVENT_NOT_OPEN, () -> a.admit(145));
            assertUnchanged(a, Outcome.EVENT_NOT_OPEN, () -> a.export(request));
            assertUnchanged(f, Outcome.EVENT_NOT_OPEN, () -> f.request(BLUE_02, A));

            a.expect(Outcome.OPENED, a.start());
            assertEquals(Outcome.ADMITTED, a.admit(145).outcome());
        }
    }

    @Test
    void onlyTheIssuerCanOpenTheEvent() throws Exception {
        Bytes forged = Venue.bytes(
                () -> EventStart.create(venue.manifest(), Venue.signer(B)).encoded());
        Bytes foreign = Venue.northLawn().start();
        try (Phone a = new Phone(venue, A, directory)) {
            a.expect(Outcome.ENROLLED, a.enroll());
            a.restart();
            assertUnchanged(a, Outcome.INVALID_MESSAGE,
                    () -> a.scanner.execute(new Command.Start(forged)));
            assertUnchanged(a, Outcome.WRONG_EVENT,
                    () -> a.scanner.execute(new Command.Start(foreign)));
        }
    }

    @Test
    void aClosedDeviceDoesNothingNew() throws Exception {
        Phone a = phones.get(A);
        Phone e = phones.get(E);
        a.expect(Outcome.ADMITTED, a.admit(145));
        Bytes request = e.expect(Outcome.REQUESTED, e.request(BLUE_02, A));
        Bytes head = a.expect(Outcome.CLOSED, a.finish());

        assertUnchanged(a, Outcome.EVENT_CLOSED, () -> a.admit(146));
        assertUnchanged(a, Outcome.EVENT_CLOSED, () -> a.admit(145));
        assertUnchanged(a, Outcome.EVENT_CLOSED, () -> a.export(request));
        assertUnchanged(a, Outcome.EVENT_CLOSED, a::start);
        assertUnchanged(a, Outcome.ALREADY_ENROLLED, a::enroll);
        assertEquals(head, assertUnchanged(a, Outcome.ALREADY_CLOSED, a::finish)
                .message().orElseThrow());
        assertEquals(head, a.snapshot().finalHead().orElseThrow());
    }

    @Test
    void theFinalHeadSignsTheEndOfTheJournal() throws Exception {
        Phone a = phones.get(A);
        a.expect(Outcome.ADMITTED, a.admit(145));

        FinalHead head = FinalHead.decode(a.expect(Outcome.CLOSED, a.finish()).toByteArray());

        head.verify(venue.manifest());
        List<JournalEntry> journal = a.journal();
        JournalEntry last = journal.get(journal.size() - 1);
        assertEquals(JournalEntry.Kind.CLOSED, last.kind());
        assertEquals(A, head.device());
        assertEquals(last.sequence(), head.sequence());
        assertEquals(last.digest(), head.digest());
    }

    /** A grant might be on its way to E, and only E can use it. */
    @Test
    void aSpareCannotCloseWhileAGrantMayStillArrive() throws Exception {
        Phone e = phones.get(E);
        Bytes grant = phones.export(BLUE_02, A, E);

        assertUnchanged(e, Outcome.REQUEST_OUTSTANDING, e::finish);

        e.expect(Outcome.IMPORTED, e.receive(grant));
        assertEquals(Outcome.ADMITTED, e.admit(146).outcome());
        e.expect(Outcome.CLOSED, e.finish());
    }

    @Test
    void aSenderMayCloseWithoutAReceiptAndCanStillShowTheGrant() throws Exception {
        Phone a = phones.get(A);
        Phone e = phones.get(E);
        Bytes request = e.expect(Outcome.REQUESTED, e.request(BLUE_02, A));
        Bytes grant = a.expect(Outcome.EXPORTED, a.export(request));
        a.expect(Outcome.CLOSED, a.finish());

        assertEquals(grant, assertUnchanged(a, Outcome.ALREADY_EXPORTED, () -> a.export(request))
                .message().orElseThrow());
        Bytes receipt = e.expect(Outcome.IMPORTED, e.receive(grant));

        assertUnchanged(a, Outcome.EVENT_CLOSED, () -> a.acknowledge(receipt));
        assertEquals(Status.SENT_UNCONFIRMED, a.status(BLUE_02));
        assertEquals(Outcome.ADMITTED, e.admit(146).outcome());
    }

    @Test
    void aClosedRecipientStillAnswersARepeatedGrant() throws Exception {
        Phone e = phones.get(E);
        Bytes grant = phones.export(BLUE_02, A, E);
        Bytes receipt = e.expect(Outcome.IMPORTED, e.receive(grant));
        e.expect(Outcome.CLOSED, e.finish());

        assertEquals(receipt, assertUnchanged(e, Outcome.ALREADY_IMPORTED, () -> e.receive(grant))
                .message().orElseThrow());
        assertEquals(Outcome.EVENT_CLOSED, e.admit(146).outcome());
    }

    /** Closing with a group in hand ends it. Nobody else can take over. */
    @Test
    void closingDoesNotPassAGroupOn() throws Exception {
        Phone a = phones.get(A);
        Phone e = phones.get(E);
        a.expect(Outcome.CLOSED, a.finish());
        Bytes request = e.expect(Outcome.REQUESTED, e.request(BLUE_02, A));

        assertEquals(Outcome.EVENT_CLOSED, a.export(request).outcome());
        assertEquals(Outcome.TRANSFER_PENDING, e.admit(146).outcome());
        // Without evidence from A, E must assume that a grant exists, so its record stays open.
        assertEquals(Outcome.REQUEST_OUTSTANDING, e.finish().outcome());
    }

    @Test
    void anUnusedDeviceCanCloseBeforeTheEventOpens() throws Exception {
        try (Phone f = new Phone(venue, F, directory)) {
            f.expect(Outcome.ENROLLED, f.enroll());
            f.restart();
            f.expect(Outcome.CLOSED, f.finish());
            f.restart();
            assertUnchanged(f, Outcome.EVENT_CLOSED, f::start);
            assertTrue(f.snapshot().finalHead().isPresent());
        }
    }
}
