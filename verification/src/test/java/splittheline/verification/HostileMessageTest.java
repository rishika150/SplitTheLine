package splittheline.verification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static splittheline.core.Venue.A;
import static splittheline.core.Venue.B;
import static splittheline.core.Venue.BLUE_02;
import static splittheline.core.Venue.E;
import static splittheline.core.Venue.F;
import static splittheline.verification.Phones.assertUnchanged;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import splittheline.core.Bytes;
import splittheline.core.Grant;
import splittheline.core.GrantChain;
import splittheline.core.JournalEntry;
import splittheline.core.ProtocolException.Reason;
import splittheline.core.Receipt;
import splittheline.core.RecordSigner;
import splittheline.core.SignedGrant;
import splittheline.core.Ticket;
import splittheline.core.TransferRequest;
import splittheline.core.UsedBitmap;
import splittheline.core.Venue;
import splittheline.core.scanner.Command;
import splittheline.core.scanner.Decision;
import splittheline.core.scanner.Outcome;

/** Damaged, forged and misdirected messages. None of them may change anything. */
class HostileMessageTest {
    private static final byte[] NO_PARENT = new byte[32];
    private static final byte[] UNUSED = new byte[16];

    @TempDir Path directory;

    private Phones phones;
    private Phone a;
    private Phone e;

    @BeforeEach
    void openVenue() throws Exception {
        phones = new Phones(Venue.northLawn(), directory);
        a = phones.get(A);
        e = phones.get(E);
    }

    @AfterEach
    void closeVenue() throws Exception {
        phones.close();
    }

    @Test
    void aGrantForAnotherDeviceIsRefused() throws Exception {
        Bytes grant = phones.export(BLUE_02, A, E);
        Phone f = phones.get(F);
        f.expect(Outcome.REQUESTED, f.request(BLUE_02, A));

        Decision decision =
                assertUnchanged(f, Outcome.NOT_FOR_THIS_DEVICE, () -> f.receive(grant));

        assertEquals(Reason.WRONG_RECIPIENT, decision.detail().orElseThrow());
        e.expect(Outcome.IMPORTED, e.receive(grant));
    }

    @Test
    void aGrantMustAnswerThisDevicesOwnRequest() throws Exception {
        Bytes unasked = chain(hop(1, A, E, new byte[16], NO_PARENT, UNUSED));
        assertUnchanged(e, Outcome.NOT_REQUESTED, () -> e.receive(unasked));

        byte[] nonce = TransferRequest.decode(e.expect(Outcome.REQUESTED,
                e.request(BLUE_02, A)).toByteArray()).nonce();
        assertUnchanged(e, Outcome.WRONG_NONCE, () -> e.receive(unasked));

        e.expect(Outcome.IMPORTED, e.receive(chain(hop(1, A, E, nonce, NO_PARENT, UNUSED))));
    }

    @Test
    void messagesOfAnotherEventAreRefused() throws Exception {
        try (Phones other = new Phones(Venue.northLawn(), directory)) {
            Bytes request =
                    other.get(E).expect(Outcome.REQUESTED, other.get(E).request(BLUE_02, A));
            Bytes grant = other.get(A).expect(Outcome.EXPORTED, other.get(A).export(request));
            Bytes receipt = other.get(E).expect(Outcome.IMPORTED, other.get(E).receive(grant));
            phones.export(BLUE_02, A, E);

            assertUnchanged(a, Outcome.WRONG_EVENT, () -> a.export(request));
            assertUnchanged(e, Outcome.WRONG_EVENT, () -> e.receive(grant));
            assertUnchanged(a, Outcome.WRONG_EVENT, () -> a.acknowledge(receipt));
        }
    }

    @Test
    void brokenOwnershipChainsAreRefused() throws Exception {
        Phone f = phones.get(F);
        byte[] nonce = TransferRequest.decode(f.expect(Outcome.REQUESTED,
                f.request(BLUE_02, E)).toByteArray()).nonce();
        SignedGrant first = hop(1, A, E, new byte[16], NO_PARENT, used(19));
        byte[] parent = first.grant().id();

        SignedGrant noHistory = hop(1, E, F, nonce, NO_PARENT, UNUSED);
        refused(f, Reason.WRONG_SOURCE, chain(noHistory));
        refused(f, Reason.BAD_PARENT,
                chain(first, hop(2, E, F, nonce, NO_PARENT, used(19))));
        refused(f, Reason.USED_BIT_CLEARED,
                chain(first, hop(2, E, F, nonce, parent, used(20))));
        refused(f, Reason.BAD_HOP,
                chain(first, hop(1, E, F, nonce, parent, used(19))));
        refused(e, Reason.REPEATED_HOLDER,
                chain(first, hop(2, E, A, nonce, parent, used(19))));

        f.expect(Outcome.IMPORTED, f.receive(
                chain(first, hop(2, E, F, nonce, parent, used(19)))));
        assertEquals(1, f.used(BLUE_02));
    }

    @Test
    void aGrantSignedByTheWrongDeviceIsRefused() throws Exception {
        byte[] nonce = TransferRequest.decode(e.expect(Outcome.REQUESTED,
                e.request(BLUE_02, A)).toByteArray()).nonce();
        Grant grant = hop(1, A, E, nonce, NO_PARENT, UNUSED).grant();

        refused(e, Reason.BAD_SIGNATURE, chain(SignedGrant.sign(grant, Venue.signer(B))));
        refused(e, Reason.BAD_SIGNATURE, chain(SignedGrant.sign(grant, Venue.issuer())));
    }

    @Test
    void requestsFromOrForTheWrongDeviceAreRefused() throws Exception {
        Bytes request = e.expect(Outcome.REQUESTED, e.request(BLUE_02, A));

        assertUnchanged(phones.get(B), Outcome.NOT_FOR_THIS_DEVICE,
                () -> phones.get(B).export(request));
        refusedExport(Reason.BAD_SIGNATURE, request(A, E, Venue.signer(F)));
        refusedExport(Reason.INELIGIBLE_DEVICE, request(A, B, Venue.signer(B)));
        refusedExport(Reason.UNKNOWN_DEVICE, request(A, 9, Venue.signer(E)));
        assertUnchanged(phones.get(F), Outcome.NOT_HOLDER,
                () -> phones.get(F).export(request(F, E, Venue.signer(E))));

        a.expect(Outcome.EXPORTED, a.export(request));
    }

    @Test
    void onlyASpareMayAskAndOnlyAPossibleHolderMayBeAsked() throws Exception {
        assertUnchanged(phones.get(B), Outcome.NOT_ELIGIBLE,
                () -> phones.get(B).request(BLUE_02, A));
        assertUnchanged(e, Outcome.NOT_ELIGIBLE, () -> e.request(BLUE_02, B));
        assertUnchanged(e, Outcome.NOT_ELIGIBLE, () -> e.request(BLUE_02, E));
        assertUnchanged(e, Outcome.NOT_ELIGIBLE, () -> e.request(BLUE_02, 9));
        assertUnchanged(e, Outcome.NOT_ELIGIBLE, () -> e.request(8, A));
        assertUnchanged(e, Outcome.NOT_ELIGIBLE, () -> e.request(-1, A));
    }

    /** E is handed a second, contradictory grant. Only a dishonest or copied sender can make one. */
    @Test
    void aConflictingGrantIsKeptAsEvidenceAndChangesNothingElse() throws Exception {
        Bytes request = e.expect(Outcome.REQUESTED, e.request(BLUE_02, A));
        byte[] nonce = TransferRequest.decode(request.toByteArray()).nonce();
        e.expect(Outcome.IMPORTED, e.receive(a.expect(Outcome.EXPORTED, a.export(request))));
        e.expect(Outcome.ADMITTED, e.admit(146));
        Bytes conflicting = chain(hop(1, A, E, nonce, NO_PARENT, used(0)));

        assertEquals(Outcome.CONFLICTING_GRANT, e.receive(conflicting).outcome());

        List<JournalEntry> journal = e.journal();
        assertEquals(JournalEntry.Kind.CONFLICT, journal.get(journal.size() - 1).kind());
        assertEquals(conflicting, journal.get(journal.size() - 1).body());
        assertEquals(1, e.used(BLUE_02));
        assertUnchanged(e, Outcome.CONFLICTING_GRANT, () -> e.receive(conflicting));
        assertEquals(Outcome.ADMITTED, e.admit(126).outcome());
    }

    @Test
    void receiptsMustMatchAnIssuedGrant() throws Exception {
        Grant grant = GrantChain.decode(phones.export(BLUE_02, A, E).toByteArray()).last();
        Grant other = hop(1, A, E, new byte[16], NO_PARENT, UNUSED).grant();
        Bytes unknown = Venue.bytes(() -> Receipt.create(other, Venue.signer(E)).encoded());
        Bytes forged = Venue.bytes(() -> Receipt.create(grant, Venue.signer(F)).encoded());

        assertUnchanged(a, Outcome.UNKNOWN_GRANT, () -> a.acknowledge(unknown));
        Decision decision =
                assertUnchanged(a, Outcome.INVALID_MESSAGE, () -> a.acknowledge(forged));
        assertEquals(Reason.BAD_SIGNATURE, decision.detail().orElseThrow());
        assertUnchanged(phones.get(B), Outcome.UNKNOWN_GRANT,
                () -> phones.get(B).acknowledge(unknown));
    }

    @Test
    void invalidTicketsAreRefused() throws Exception {
        Bytes forged = Venue.bytes(() -> Ticket.issue(
                phones.venue.manifest(), 145, Venue.signer(E)).encoded());
        byte[] renumbered = phones.venue.ticket(145).toByteArray();
        renumbered[37]++;
        byte[] zero = ByteBuffer.allocate(38).put((byte) 1).put((byte) 1)
                .put(phones.venue.manifest().digest()).putInt(0).array();
        Bytes signedZero = Venue.bytes(() -> {
            byte[] signature = Venue.issuer().sign(zero);
            return ByteBuffer.allocate(39 + signature.length)
                    .put(zero).put((byte) signature.length).put(signature).array();
        });

        invalidTicket(Reason.BAD_SIGNATURE, forged);
        invalidTicket(Reason.BAD_SIGNATURE, Bytes.of(renumbered));
        invalidTicket(Reason.BAD_TICKET_NUMBER, signedZero);
        invalidTicket(Reason.BAD_LENGTH, Bytes.of(new byte[0]));
    }

    /** Showing the wrong QR code to a screen must be harmless. */
    @Test
    void everyMessageIsRefusedWhereItDoesNotBelong() throws Exception {
        Bytes request = e.expect(Outcome.REQUESTED, e.request(BLUE_02, A));
        Bytes grant = a.expect(Outcome.EXPORTED, a.export(request));
        Bytes receipt = e.expect(Outcome.IMPORTED, e.receive(grant));
        Bytes ticket = phones.venue.ticket(145);
        Bytes start = phones.venue.start();
        Bytes manifest = phones.venue.signedManifest();
        Bytes head = phones.get(B).expect(Outcome.CLOSED, phones.get(B).finish());
        for (Phone phone : List.of(a, e)) {
            for (Bytes other : List.of(request, grant, receipt, start, manifest, head)) {
                assertUnchanged(phone, Outcome.INVALID_TICKET, () -> phone.scan(other));
            }
            for (Bytes other : List.of(ticket, grant, receipt, start, manifest, head)) {
                assertUnchanged(phone, Outcome.INVALID_MESSAGE, () -> phone.export(other));
            }
            for (Bytes other : List.of(ticket, request, receipt, start, manifest, head)) {
                assertUnchanged(phone, Outcome.INVALID_MESSAGE, () -> phone.receive(other));
            }
            for (Bytes other : List.of(ticket, request, grant, start, manifest, head)) {
                assertUnchanged(phone, Outcome.INVALID_MESSAGE, () -> phone.acknowledge(other));
            }
            for (Bytes other : List.of(ticket, request, grant, receipt, manifest, head)) {
                assertUnchanged(phone, Outcome.INVALID_MESSAGE,
                        () -> phone.scanner.execute(new Command.Start(other)));
                assertUnchanged(phone, Outcome.INVALID_MANIFEST, () -> phone.enroll(
                        (other.equals(manifest) ? start : other).toByteArray(),
                        Venue.issuerKey(), phone.id, Venue.keyOf(phone.id)));
            }
        }
    }

    private void refused(Phone phone, Reason reason, Bytes chain) throws Exception {
        Decision decision =
                assertUnchanged(phone, Outcome.INVALID_MESSAGE, () -> phone.receive(chain));
        assertEquals(reason, decision.detail().orElseThrow());
    }

    private void refusedExport(Reason reason, Bytes request) throws Exception {
        Decision decision =
                assertUnchanged(a, Outcome.INVALID_MESSAGE, () -> a.export(request));
        assertEquals(reason, decision.detail().orElseThrow());
    }

    private void invalidTicket(Reason reason, Bytes ticket) throws Exception {
        Decision decision =
                assertUnchanged(a, Outcome.INVALID_TICKET, () -> a.scan(ticket));
        assertEquals(reason, decision.detail().orElseThrow());
    }

    private Bytes request(int source, int recipient, RecordSigner signer) {
        return Venue.bytes(() -> TransferRequest.create(phones.venue.manifest(), BLUE_02, source,
                recipient, new byte[16], signer).encoded());
    }

    private SignedGrant hop(
            int hop, int source, int destination, byte[] nonce, byte[] parent, byte[] used)
            throws Exception {
        return SignedGrant.sign(Grant.create(phones.venue.manifest().digest(), BLUE_02, hop, source,
                destination, nonce, parent, used), Venue.signer(source));
    }

    private static Bytes chain(SignedGrant first) {
        return Bytes.of(GrantChain.of(first).encoded());
    }

    private static Bytes chain(SignedGrant first, SignedGrant second) {
        return Bytes.of(GrantChain.of(first, second).encoded());
    }

    private static byte[] used(int position) {
        return UsedBitmap.empty().with(position).toByteArray();
    }
}
