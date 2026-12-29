package splittheline.reconciliation;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import splittheline.core.Bytes;
import splittheline.core.EventManifest;
import splittheline.core.EventStart;
import splittheline.core.Grant;
import splittheline.core.GrantChain;
import splittheline.core.JournalEntry;
import splittheline.core.ProtocolException;
import splittheline.core.Receipt;
import splittheline.core.Ticket;
import splittheline.core.TicketGroup;
import splittheline.core.TransferRequest;
import splittheline.core.UsedBitmap;

/**
 * Goes through the unbroken part of one phone's journal and asks of each entry whether a phone that keeps
 * to the rules could have written it. It stops at the first one that it could not have.
 *
 * <p>A phone makes a similar check of itself when it starts. This one does not rely on that, because the
 * phone that is being examined is the one in question.
 */
final class Replay {
    private final EventManifest manifest;
    private final int device;
    private final Map<Long, UsedBitmap> live = new HashMap<>();
    private final Set<Long> held = new HashSet<>();
    private final List<TransferRequest> requests = new ArrayList<>();
    private final Map<Long, Grant> given = new HashMap<>();
    private final Set<Long> confirmed = new HashSet<>();
    private boolean isOpen;
    private boolean isClosed;
    private JournalEntry impossible;

    private Replay(EventManifest manifest, int device) {
        this.manifest = manifest;
        this.device = device;
    }

    static Replay of(Journal journal, EventManifest manifest) {
        Replay replay = new Replay(manifest, journal.device);
        for (JournalEntry entry : journal.unbroken) {
            if (!replay.isPossible(entry)) {
                replay.impossible = entry;
                break;
            }
        }
        return replay;
    }

    Optional<JournalEntry> impossible() {
        return Optional.ofNullable(impossible);
    }

    /** Requests for lanes that never came. */
    List<TransferRequest> unanswered() {
        return requests.stream().filter(request -> !held.contains(request.group())).toList();
    }

    private boolean isPossible(JournalEntry entry) {
        if (isClosed || (entry.sequence() == 1) != (entry.kind() == JournalEntry.Kind.ENROLLED)) {
            return false;
        }
        try {
            byte[] body = entry.body().toByteArray();
            return entry.operationId().equals(Bytes.of(operationOf(entry, body)))
                    && carryOut(entry.kind(), body);
        } catch (ProtocolException | IllegalArgumentException e) {
            return false;
        }
    }

    private byte[] operationOf(JournalEntry entry, byte[] body) throws ProtocolException {
        return switch (entry.kind()) {
            case ENROLLED, OPENED, CLOSED -> manifest.digest();
            case ADMITTED -> Ticket.idOf(manifest, ticketIn(body));
            case REQUESTED -> TransferRequest.decode(body).id();
            case EXPORTED, IMPORTED, CONFLICT -> GrantChain.decode(body).last().id();
            case ACKNOWLEDGED -> Receipt.decode(body).grantId();
        };
    }

    private boolean carryOut(JournalEntry.Kind kind, byte[] body) throws ProtocolException {
        switch (kind) {
            case ENROLLED -> {
                for (TicketGroup group : manifest.groups()) {
                    if (group.owner() == device) {
                        live.put(group.index(), UsedBitmap.empty());
                        held.add(group.index());
                    }
                }
                return body.length == 0;
            }
            case OPENED -> {
                EventStart.decode(body).verify(manifest);
                boolean first = !isOpen;
                isOpen = true;
                return first;
            }
            case CLOSED -> {
                isClosed = true;
                return body.length == 0 && unanswered().isEmpty();
            }
            default -> {
                return isOpen && carryOutWhileOpen(kind, body);
            }
        }
    }

    private boolean carryOutWhileOpen(JournalEntry.Kind kind, byte[] body)
            throws ProtocolException {
        return switch (kind) {
            case ADMITTED -> admitted(ticketIn(body));
            case REQUESTED -> requested(TransferRequest.decode(body));
            case EXPORTED -> exported(GrantChain.decode(body));
            case IMPORTED -> imported(GrantChain.decode(body));
            case ACKNOWLEDGED -> acknowledged(Receipt.decode(body));
            case CONFLICT -> {
                GrantChain chain = GrantChain.decode(body);
                chain.verifyFor(manifest, device);
                yield held.contains(chain.last().group());
            }
            case ENROLLED, OPENED, CLOSED -> throw new IllegalArgumentException();
        };
    }

    private boolean admitted(long ticket) {
        TicketGroup group = manifest.groupOfTicket(ticket);
        UsedBitmap used = live.get(group.index());
        int position = group.positionOf(ticket);
        if (used == null || used.isUsed(position)) {
            return false;
        }
        live.put(group.index(), used.with(position));
        return true;
    }

    private boolean requested(TransferRequest request) throws ProtocolException {
        request.verify(manifest);
        boolean fresh = !held.contains(request.group()) && requests.stream().noneMatch(other ->
                other.group() == request.group() && other.source() == request.source());
        requests.add(request);
        return request.recipient() == device && fresh;
    }

    private boolean exported(GrantChain chain) throws ProtocolException {
        Grant grant = chain.last();
        chain.verifyFor(manifest, grant.destination());
        UsedBitmap used = live.remove(grant.group());
        given.put(grant.group(), grant);
        return grant.source() == device && used != null
                && Arrays.equals(used.toByteArray(), grant.bitmap());
    }

    private boolean imported(GrantChain chain) throws ProtocolException {
        Grant grant = chain.last();
        chain.verifyFor(manifest, device);
        boolean asked = requests.stream().anyMatch(request -> request.group() == grant.group()
                && request.source() == grant.source()
                && Arrays.equals(request.nonce(), grant.nonce()));
        live.put(grant.group(), UsedBitmap.of(grant.bitmap()));
        return asked && held.add(grant.group());
    }

    private boolean acknowledged(Receipt receipt) throws ProtocolException {
        receipt.verify(manifest);
        Grant grant = given.get(receipt.group());
        return grant != null && receipt.isFor(grant) && confirmed.add(receipt.group());
    }

    static long ticketIn(byte[] body) {
        if (body.length != Integer.BYTES) {
            throw new IllegalArgumentException("a ticket number has four bytes");
        }
        return Integer.toUnsignedLong(ByteBuffer.wrap(body).getInt());
    }
}
