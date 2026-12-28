package splittheline.core.scanner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static splittheline.core.Venue.A;
import static splittheline.core.Venue.B;
import static splittheline.core.Venue.BLUE_02;
import static splittheline.core.Venue.E;
import static splittheline.core.Venue.F;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import splittheline.core.EventManifest;
import splittheline.core.Grant;
import splittheline.core.GrantChain;
import splittheline.core.Receipt;
import splittheline.core.SignedGrant;
import splittheline.core.TransferRequest;
import splittheline.core.UsedBitmap;
import splittheline.core.Venue;

/** The decisions alone, with no storage. How they are carried out is tested with real databases. */
class RulesTest {
    private static final Holding LIVE = Holding.received(BLUE_02, UsedBitmap.empty().with(19));
    private static final Holding GIVEN_UP = LIVE.relinquish();

    private final EventManifest manifest = Venue.northLawn().manifest();

    @Test
    void onlyALiveHoldingAdmitsAnUnusedTicket() throws Exception {
        OutgoingTransfer unconfirmed = new OutgoingTransfer(fromAToE(), Optional.empty());
        OutgoingTransfer confirmed = new OutgoingTransfer(
                fromAToE(), Optional.of(Receipt.create(fromAToE().last(), Venue.signer(E))));

        assertEquals(Outcome.ADMITTED, admit(LIVE, null, false, 20));
        assertEquals(Outcome.ALREADY_ADMITTED, admit(LIVE, null, false, 19));
        assertEquals(Outcome.WRONG_GROUP, admit(null, null, false, 20));
        assertEquals(Outcome.TRANSFER_PENDING, admit(null, null, true, 20));
        assertEquals(Outcome.TRANSFER_PENDING, admit(GIVEN_UP, unconfirmed, false, 20));
        assertEquals(Outcome.AUTHORITY_TRANSFERRED, admit(GIVEN_UP, confirmed, false, 20));
        assertEquals(Outcome.ALREADY_ADMITTED, admit(GIVEN_UP, confirmed, false, 19));
    }

    @Test
    void nothingIsAdmittedOutsideTheEvent() {
        assertEquals(Outcome.EVENT_NOT_OPEN, Rules.admit(
                Phase.READY, Optional.of(LIVE), Optional.empty(), false, 20));
        assertEquals(Outcome.EVENT_CLOSED, Rules.admit(
                Phase.CLOSED, Optional.of(LIVE), Optional.empty(), false, 20));
    }

    @Test
    void aGroupThatWasGivenUpCannotBeUsedOrGivenUpAgain() {
        assertThrows(IllegalStateException.class, () -> GIVEN_UP.admit(20));
        assertThrows(IllegalStateException.class, GIVEN_UP::relinquish);
    }

    /** The first owner is a scanner. After that, the holder that gives is itself a spare. */
    @Test
    void aSpareMayGiveWhatItHasReceived() throws Exception {
        IncomingTransfer received = received(fromAToE(), E);

        assertEquals(Outcome.EXPORTED, export(request(A, E), null));
        assertEquals(Outcome.EXPORTED, export(request(E, F), received));
    }

    @Test
    void aGroupMovesTwiceAtMostAndNeverBack() throws Exception {
        IncomingTransfer received = received(fromAToEToF(), F);

        assertEquals(Outcome.PRIOR_HOLDER, export(request(F, E), received));
        Venue threeSpares = new Venue(manifest.eventId(), 1_000, 4, 3, 2);
        assertEquals(Outcome.TRANSFER_LIMIT_REACHED, Rules.export(Phase.OPEN,
                threeSpares.manifest(), request(F, 7), Optional.of(LIVE), Optional.of(received),
                Optional.empty()));
    }

    @Test
    void onlySparesAskAndOnlyPossibleHoldersAreAsked() {
        assertEquals(Outcome.REQUESTED, ask(E, A));
        assertEquals(Outcome.REQUESTED, ask(E, F));
        assertEquals(Outcome.NOT_ELIGIBLE, ask(B, A));
        assertEquals(Outcome.NOT_ELIGIBLE, ask(E, B));
        assertEquals(Outcome.NOT_ELIGIBLE, ask(E, E));
        assertEquals(Outcome.PRIOR_HOLDER, Rules.request(Phase.OPEN, manifest, E, BLUE_02, F,
                Optional.of(GIVEN_UP), Optional.empty()));
    }

    @Test
    void aGrantIsReceivedOnceAndOnlyIfAskedFor() throws Exception {
        Grant grant = fromAToE().last();
        Optional<TransferRequest> asked = Optional.of(request(A, E));
        Optional<TransferRequest> otherNonce = Optional.of(TransferRequest.create(
                manifest, BLUE_02, A, E, UsedBitmap.empty().with(1).toByteArray(),
                Venue.signer(E)));
        Optional<IncomingTransfer> earlier = Optional.of(received(fromAToE(), E));

        assertEquals(Outcome.IMPORTED,
                Rules.receive(Phase.OPEN, grant, Optional.empty(), asked));
        assertEquals(Outcome.NOT_REQUESTED,
                Rules.receive(Phase.OPEN, grant, Optional.empty(), Optional.empty()));
        assertEquals(Outcome.WRONG_NONCE,
                Rules.receive(Phase.OPEN, grant, Optional.empty(), otherNonce));
        assertEquals(Outcome.ALREADY_IMPORTED,
                Rules.receive(Phase.CLOSED, grant, earlier, asked));
        assertEquals(Outcome.CONFLICTING_GRANT, Rules.receive(Phase.OPEN,
                hop(1, A, E, new byte[32], 3).grant(), earlier, asked));
    }

    @Test
    void aDeviceStaysAvailableWhileAGrantMayArrive() {
        assertEquals(Outcome.REQUEST_OUTSTANDING, Rules.close(Phase.OPEN, true));
        assertEquals(Outcome.CLOSED, Rules.close(Phase.OPEN, false));
        assertEquals(Outcome.ALREADY_CLOSED, Rules.close(Phase.CLOSED, false));
    }

    private static Outcome admit(
            Holding holding, OutgoingTransfer outgoing, boolean requested, int position) {
        return Rules.admit(Phase.OPEN, Optional.ofNullable(holding),
                Optional.ofNullable(outgoing), requested, position);
    }

    private Outcome export(TransferRequest request, IncomingTransfer received) {
        return Rules.export(Phase.OPEN, manifest, request, Optional.of(LIVE),
                Optional.ofNullable(received), Optional.empty());
    }

    private Outcome ask(int device, int source) {
        return Rules.request(Phase.OPEN, manifest, device, BLUE_02, source,
                Optional.empty(), Optional.empty());
    }

    private TransferRequest request(int source, int recipient) throws Exception {
        return TransferRequest.create(manifest, BLUE_02, source, recipient, new byte[16],
                Venue.signer(recipient));
    }

    private static IncomingTransfer received(GrantChain chain, int device) throws Exception {
        return new IncomingTransfer(chain, Receipt.create(chain.last(), Venue.signer(device)));
    }

    private GrantChain fromAToE() throws Exception {
        return GrantChain.of(hop(1, A, E, new byte[32], 19));
    }

    private GrantChain fromAToEToF() throws Exception {
        return fromAToE().then(hop(2, E, F, fromAToE().last().id(), 19));
    }

    private SignedGrant hop(int hop, int source, int destination, byte[] parent, int used)
            throws Exception {
        return SignedGrant.sign(Grant.create(manifest.digest(), BLUE_02, hop, source, destination,
                new byte[16], parent, UsedBitmap.empty().with(used).toByteArray()),
                Venue.signer(source));
    }
}
