package splittheline.core.scanner;

import java.util.Arrays;
import java.util.Optional;
import splittheline.core.EventManifest;
import splittheline.core.Grant;
import splittheline.core.GrantChain;
import splittheline.core.Receipt;
import splittheline.core.SignedGrant;
import splittheline.core.TransferRequest;

/**
 * What a device may do, given what it has on record. Nothing here reads storage, a clock or a key.
 * Each rule answers with the outcome of going ahead, or with the reason not to.
 */
final class Rules {
    private Rules() {}

    static Outcome admit(
            Phase phase,
            Optional<Holding> holding,
            Optional<OutgoingTransfer> outgoing,
            boolean requested,
            int position) {
        if (phase != Phase.OPEN) {
            return notOpen(phase);
        }
        if (!holding.isPresent()) {
            return requested ? Outcome.TRANSFER_PENDING : Outcome.WRONG_GROUP;
        }
        // A used bit never clears, so this stays true after the group has been given up.
        if (holding.get().used().isUsed(position)) {
            return Outcome.ALREADY_ADMITTED;
        }
        return holding.get().live() ? Outcome.ADMITTED : givenUp(outgoing);
    }

    static Outcome request(
            Phase phase, EventManifest manifest, int device, long group, int source,
            Optional<Holding> holding, Optional<TransferRequest> saved) {
        if (phase != Phase.OPEN) {
            return notOpen(phase);
        }
        if (holding.isPresent()) {
            return Outcome.PRIOR_HOLDER;
        }
        // A grant for the saved nonce may already exist, so a request is never replaced.
        if (saved.isPresent()) {
            return Outcome.ALREADY_REQUESTED;
        }
        boolean eligible = manifest.maxTransfers() > 0
                && manifest.isSpare(device)
                && source != device
                && manifest.mayHold(source, group);
        return eligible ? Outcome.REQUESTED : Outcome.NOT_ELIGIBLE;
    }

    static Outcome export(
            Phase phase,
            EventManifest manifest,
            TransferRequest request,
            Optional<Holding> holding,
            Optional<IncomingTransfer> incoming,
            Optional<OutgoingTransfer> outgoing) {
        if (outgoing.isPresent() && answers(outgoing.get().chain().last(), request)) {
            return Outcome.ALREADY_EXPORTED;
        }
        if (phase != Phase.OPEN) {
            return notOpen(phase);
        }
        if (!holding.isPresent()) {
            return Outcome.NOT_HOLDER;
        }
        if (!holding.get().live()) {
            return givenUp(outgoing);
        }
        if (incoming.isPresent() && hasHeld(request.recipient(), incoming.get().chain())) {
            return Outcome.PRIOR_HOLDER;
        }
        int hops = incoming.map(transfer -> transfer.chain().hops().size()).orElse(0);
        return hops < manifest.maxTransfers() ? Outcome.EXPORTED : Outcome.TRANSFER_LIMIT_REACHED;
    }

    /** Looks for an earlier import first, so that a repeated grant never touches newer state. */
    static Outcome receive(
            Phase phase,
            Grant grant,
            Optional<IncomingTransfer> earlier,
            Optional<TransferRequest> request) {
        if (earlier.isPresent()
                && Arrays.equals(earlier.get().chain().last().id(), grant.id())) {
            return Outcome.ALREADY_IMPORTED;
        }
        if (phase != Phase.OPEN) {
            return notOpen(phase);
        }
        if (earlier.isPresent()) {
            return Outcome.CONFLICTING_GRANT;
        }
        if (!request.isPresent()) {
            return Outcome.NOT_REQUESTED;
        }
        return answers(grant, request.get()) ? Outcome.IMPORTED : Outcome.WRONG_NONCE;
    }

    static Outcome acknowledge(
            Phase phase, Receipt receipt, Optional<OutgoingTransfer> outgoing) {
        if (!outgoing.isPresent() || !receipt.isFor(outgoing.get().chain().last())) {
            return Outcome.UNKNOWN_GRANT;
        }
        if (outgoing.get().receipt().isPresent()) {
            return Outcome.ALREADY_ACKNOWLEDGED;
        }
        return phase == Phase.OPEN ? Outcome.ACKNOWLEDGED : notOpen(phase);
    }

    static Outcome close(Phase phase, boolean requestOutstanding) {
        if (phase == Phase.CLOSED) {
            return Outcome.ALREADY_CLOSED;
        }
        return requestOutstanding ? Outcome.REQUEST_OUTSTANDING : Outcome.CLOSED;
    }

    private static Outcome notOpen(Phase phase) {
        return phase == Phase.CLOSED ? Outcome.EVENT_CLOSED : Outcome.EVENT_NOT_OPEN;
    }

    private static Outcome givenUp(Optional<OutgoingTransfer> outgoing) {
        boolean confirmed = outgoing.flatMap(OutgoingTransfer::receipt).isPresent();
        return confirmed ? Outcome.AUTHORITY_TRANSFERRED : Outcome.TRANSFER_PENDING;
    }

    private static boolean answers(Grant grant, TransferRequest request) {
        return grant.source() == request.source()
                && grant.destination() == request.recipient()
                && Arrays.equals(grant.nonce(), request.nonce());
    }

    private static boolean hasHeld(int device, GrantChain chain) {
        for (SignedGrant hop : chain.hops()) {
            if (hop.grant().source() == device || hop.grant().destination() == device) {
                return true;
            }
        }
        return false;
    }
}
