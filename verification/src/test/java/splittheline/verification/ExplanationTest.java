package splittheline.verification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static splittheline.core.Venue.A;
import static splittheline.core.Venue.B;
import static splittheline.core.Venue.BLUE_01;
import static splittheline.core.Venue.BLUE_02;
import static splittheline.core.Venue.E;
import static splittheline.core.Venue.F;

import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import splittheline.core.Bytes;
import splittheline.core.Grant;
import splittheline.core.GrantChain;
import splittheline.core.SignedGrant;
import splittheline.core.Ticket;
import splittheline.core.TransferRequest;
import splittheline.core.Venue;
import splittheline.core.scanner.Decision;
import splittheline.core.scanner.LocalSnapshot;
import splittheline.core.scanner.LocalSnapshot.Message;
import splittheline.core.scanner.LocalSnapshot.Status;
import splittheline.core.scanner.Outcome;
import splittheline.verification.FaultyStore.Fault;

/**
 * An answer has to be enough to explain itself: which ticket, which group and its label, what to show
 * next, or why a message was not accepted. What cannot be trusted must not be repeated as a fact.
 */
class ExplanationTest {
    @TempDir Path directory;

    private final Set<Outcome> seen = EnumSet.noneOf(Outcome.class);
    private Phones phones;

    @BeforeEach
    void openVenue() throws Exception {
        phones = new Phones(new Venue(UUID.randomUUID(), 1_000, 4, 3, 2), directory);
    }

    @AfterEach
    void closeVenue() throws Exception {
        phones.close();
    }

    @Test
    void everyPossibleAnswerExplainsItself() throws Exception {
        Phone a = phones.get(A);
        Phone b = phones.get(B);
        Phone e = phones.get(E);
        Phone f = phones.get(F);
        Phone g = phones.get(7);

        aboutTicket(Outcome.ADMITTED, a.admit(145));
        aboutTicket(Outcome.ALREADY_ADMITTED, a.admit(145));
        aboutTicket(Outcome.WRONG_GROUP, b.admit(145));
        notTrusted(Outcome.WRONG_EVENT, a.scan(Venue.northLawn().ticket(145)));
        notTrusted(Outcome.INVALID_TICKET, a.scan(Venue.bytes(() -> Ticket.issue(
                phones.venue.manifest(), 146, Venue.signer(E)).encoded())));
        a.store.failNextWrite(Fault.LOST);
        aboutTicket(Outcome.STORAGE_FAILURE, a.admit(146));
        a.store.failNextWrite(Fault.COMMITTED_UNKNOWN);
        aboutTicket(Outcome.OUTCOME_UNCERTAIN, a.admit(147));

        Bytes request = showing(Outcome.REQUESTED, e.request(BLUE_02, A));
        assertEquals(request, showing(Outcome.ALREADY_REQUESTED, e.request(BLUE_02, A)));
        aboutGroup(Outcome.NOT_ELIGIBLE, b.request(BLUE_02, A));
        aboutTicket(Outcome.TRANSFER_PENDING, e.admit(146));
        about(Outcome.REQUEST_OUTSTANDING, e.finish());
        aboutGroup(Outcome.NOT_FOR_THIS_DEVICE, b.export(request));
        aboutGroup(Outcome.NOT_HOLDER, f.export(Venue.bytes(() -> TransferRequest.create(
                phones.venue.manifest(), BLUE_02, F, E, new byte[16], Venue.signer(E)).encoded())));
        a.signer = Venue.signer(B);
        a.restart();
        aboutGroup(Outcome.SIGNING_FAILED, a.export(request));
        a.signer = Venue.signer(A);
        a.restart();

        Bytes grant = showing(Outcome.EXPORTED, a.export(request));
        assertEquals(grant, showing(Outcome.ALREADY_EXPORTED, a.export(request)));
        aboutTicket(Outcome.TRANSFER_PENDING, a.admit(146));
        aboutGroup(Outcome.NOT_FOR_THIS_DEVICE, f.receive(grant));
        notTrusted(Outcome.INVALID_MESSAGE, e.receive(request));
        Bytes other = grant(e, BLUE_02, new byte[16]);
        aboutGroup(Outcome.WRONG_NONCE, e.receive(other));
        aboutGroup(Outcome.NOT_REQUESTED, e.receive(grant(e, BLUE_01, new byte[16])));
        Bytes receipt = showing(Outcome.IMPORTED, e.receive(grant));
        assertEquals(receipt, showing(Outcome.ALREADY_IMPORTED, e.receive(grant)));
        aboutGroup(Outcome.CONFLICTING_GRANT, e.receive(other));
        aboutGroup(Outcome.ACKNOWLEDGED, a.acknowledge(receipt));
        aboutGroup(Outcome.ALREADY_ACKNOWLEDGED, a.acknowledge(receipt));
        aboutGroup(Outcome.UNKNOWN_GRANT, b.acknowledge(receipt));
        aboutTicket(Outcome.AUTHORITY_TRANSFERRED, a.admit(146));
        aboutGroup(Outcome.PRIOR_HOLDER, e.request(BLUE_02, F));
        phones.handOver(BLUE_02, E, F);
        aboutGroup(Outcome.TRANSFER_LIMIT_REACHED,
                f.export(showing(Outcome.REQUESTED, g.request(BLUE_02, F))));

        about(Outcome.ALREADY_OPEN, b.start());
        about(Outcome.ALREADY_ENROLLED, b.enroll());
        about(Outcome.OTHER_ENROLLMENT, b.enroll(
                phones.venue.signedManifest().toByteArray(), Venue.issuerKey(), A, Venue.keyOf(A)));
        about(Outcome.NOT_ENROLLED, b.enroll(
                phones.venue.signedManifest().toByteArray(), Venue.issuerKey(), 9, Venue.keyOf(9)));
        notTrusted(Outcome.INVALID_MANIFEST, b.enroll(
                phones.venue.start().toByteArray(), Venue.issuerKey(), B, Venue.keyOf(B)));
        Bytes head = b.finish().message().orElseThrow();
        assertEquals(head, about(Outcome.ALREADY_CLOSED, b.finish()).message().orElseThrow());
        aboutTicket(Outcome.EVENT_CLOSED, b.admit(251));
        try (Phone c = new Phone(phones.venue, 3, directory)) {
            about(Outcome.ENROLLED, c.enroll());
            c.restart();
            aboutTicket(Outcome.EVENT_NOT_OPEN, c.admit(501));
            about(Outcome.OPENED, c.start());
            about(Outcome.CLOSED, c.finish());
        }

        assertEquals(EnumSet.allOf(Outcome.class), seen);
    }

    /** Which message is late can be read from what each side still has to show. */
    @Test
    void eachSideKnowsWhichMessageIsStillMissing() throws Exception {
        Phone a = phones.get(A);
        Phone e = phones.get(E);
        Bytes request = e.request(BLUE_02, A).message().orElseThrow();
        waiting(e, Status.REQUESTED, new Message(Message.Type.REQUEST, A, request));
        waiting(a, Status.ACTIVE);

        Bytes grant = a.export(request).message().orElseThrow();
        waiting(a, Status.SENT_UNCONFIRMED, new Message(Message.Type.GRANT, E, grant));
        waiting(e, Status.REQUESTED, new Message(Message.Type.REQUEST, A, request));

        Bytes receipt = e.receive(grant).message().orElseThrow();
        waiting(e, Status.ACTIVE, new Message(Message.Type.RECEIPT, A, receipt));
        waiting(a, Status.SENT_UNCONFIRMED, new Message(Message.Type.GRANT, E, grant));

        a.acknowledge(receipt);
        waiting(a, Status.SENT_CONFIRMED);
        // E never learns that its receipt arrived, so it keeps offering it.
        waiting(e, Status.ACTIVE, new Message(Message.Type.RECEIPT, A, receipt));
        assertEquals(Outcome.Kind.REPEATED, e.receive(grant).outcome().kind());
        assertEquals(Outcome.Kind.REPEATED, a.acknowledge(receipt).outcome().kind());
    }

    private static void waiting(Phone phone, Status status, Message... messages) throws Exception {
        LocalSnapshot before = phone.snapshot();
        phone.restart();
        assertEquals(before, phone.snapshot());
        LocalSnapshot.GroupView view = before.group(BLUE_02).orElseThrow();
        assertEquals(status, view.status());
        assertEquals(List.of(messages), view.messages());
    }

    private Bytes grant(Phone to, long group, byte[] nonce) {
        return Venue.bytes(() -> GrantChain.of(SignedGrant.sign(Grant.create(
                phones.venue.manifest().digest(), group, 1, A, to.id, nonce, new byte[32],
                new byte[16]), Venue.signer(A))).encoded());
    }

    private Decision about(Outcome expected, Decision decision) {
        assertEquals(expected, decision.outcome(), decision.toString());
        assertEquals(expected == Outcome.ADMITTED, decision.admits());
        seen.add(expected);
        return decision;
    }

    private void aboutTicket(Outcome expected, Decision decision) {
        about(expected, decision);
        long ticket = decision.ticket().orElseThrow();
        assertEquals(phones.venue.manifest().groupOfTicket(ticket), decision.group().orElseThrow());
        assertTrue(decision.message().isEmpty() && decision.detail().isEmpty());
    }

    private Decision aboutGroup(Outcome expected, Decision decision) {
        about(expected, decision);
        assertTrue(decision.group().isPresent(), decision + " does not name its group");
        return decision;
    }

    private Bytes showing(Outcome expected, Decision decision) {
        return aboutGroup(expected, decision).message().orElseThrow();
    }

    /** The reason is given, but nothing that an unverified message claims. */
    private void notTrusted(Outcome expected, Decision decision) {
        about(expected, decision);
        assertTrue(decision.detail().isPresent(), decision + " does not say why");
        assertTrue(decision.ticket().isEmpty() && decision.group().isEmpty()
                && decision.message().isEmpty());
    }
}
