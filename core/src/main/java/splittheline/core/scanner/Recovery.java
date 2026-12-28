package splittheline.core.scanner;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import splittheline.core.Bytes;
import splittheline.core.EventManifest;
import splittheline.core.EventStart;
import splittheline.core.FinalHead;
import splittheline.core.Grant;
import splittheline.core.GrantChain;
import splittheline.core.JournalEntry;
import splittheline.core.ProtocolException;
import splittheline.core.Receipt;
import splittheline.core.Ticket;
import splittheline.core.TicketGroup;
import splittheline.core.TransferRequest;
import splittheline.core.UsedBitmap;
import splittheline.core.scanner.RecoveryException.Problem;

/**
 * Decides whether a device may continue from its stored records. It replays the journal from the
 * beginning, and the result has to be exactly the stored state.
 *
 * <p>This finds damage and partial writes. It cannot find a store that was replaced by an older
 * copy of itself, or a journal that lost its latest entries together with their effects.
 */
final class Recovery {
    private final Records records;
    private final EventManifest manifest;
    private final int device;

    private Phase phase = Phase.READY;
    private final Map<Long, Holding> holdings = new HashMap<>();
    private final List<Long> admissions = new ArrayList<>();
    private final List<Bytes> requests = new ArrayList<>();
    private final Map<Long, GrantChain> outgoing = new HashMap<>();
    private final Map<Long, Bytes> receipts = new HashMap<>();
    private final Map<Long, GrantChain> incoming = new HashMap<>();

    private Recovery(Records records, Enrollment enrollment) {
        this.records = records;
        this.manifest = enrollment.manifest().manifest();
        this.device = enrollment.device();
    }

    static Enrollment check(Records records) throws RecoveryException {
        if (!records.enrollment().isPresent()) {
            throw new RecoveryException(Problem.NOT_ENROLLED, "there is no enrollment");
        }
        Enrollment enrollment = records.enrollment().get();
        try {
            enrollment.manifest().verify(enrollment.manifest().manifest().issuerKey());
            Recovery recovery = new Recovery(records, enrollment);
            recovery.replayJournal();
            recovery.compare(enrollment);
        } catch (ProtocolException e) {
            throw new RecoveryException(
                    Problem.INVALID_RECORD, "a stored message does not verify", e);
        }
        return enrollment;
    }

    private void replayJournal() throws RecoveryException, ProtocolException {
        JournalEntry last = null;
        for (JournalEntry entry : records.journal()) {
            String where = "entry " + entry.sequence() + " " + entry.kind();
            possible(entry.follows(last, manifest, device), where);
            possible((last == null) == (entry.kind() == JournalEntry.Kind.ENROLLED), where);
            try {
                replay(entry, where);
            } catch (IllegalArgumentException | IllegalStateException e) {
                throw new RecoveryException(Problem.BROKEN_JOURNAL, where, e);
            }
            last = entry;
        }
        possible(last != null, "there are no entries");
    }

    private void replay(JournalEntry entry, String where)
            throws RecoveryException, ProtocolException {
        byte[] body = entry.body().toByteArray();
        switch (entry.kind()) {
            case ENROLLED:
                identified(entry, manifest.digest(), where);
                for (TicketGroup group : manifest.groups()) {
                    if (group.owner() == device) {
                        holdings.put(group.index(),
                                Holding.received(group.index(), UsedBitmap.empty()));
                    }
                }
                return;
            case OPENED:
                identified(entry, manifest.digest(), where);
                possible(phase == Phase.READY, where);
                EventStart.decode(body).verify(manifest);
                phase = Phase.OPEN;
                return;
            case CLOSED:
                identified(entry, manifest.digest(), where);
                possible(phase != Phase.CLOSED, where);
                phase = Phase.CLOSED;
                return;
            default:
                possible(phase == Phase.OPEN, where);
        }
        switch (entry.kind()) {
            case ADMITTED:
                replayAdmission(entry, body, where);
                return;
            case REQUESTED:
                TransferRequest request = TransferRequest.decode(body);
                request.verify(manifest);
                identified(entry, request.id(), where);
                possible(request.recipient() == device, where);
                possible(!holdings.containsKey(request.group()), where);
                requests.add(entry.body());
                return;
            case EXPORTED:
                replayExport(entry, GrantChain.decode(body), where);
                return;
            case IMPORTED:
                replayImport(entry, GrantChain.decode(body), where);
                return;
            case ACKNOWLEDGED:
                Receipt receipt = Receipt.decode(body);
                receipt.verify(manifest);
                identified(entry, receipt.grantId(), where);
                GrantChain sent = outgoing.get(receipt.group());
                possible(sent != null && receipt.isFor(sent.last()), where);
                possible(receipts.put(receipt.group(), entry.body()) == null, where);
                return;
            case CONFLICT:
                GrantChain conflicting = GrantChain.decode(body);
                conflicting.verifyFor(manifest, device);
                identified(entry, conflicting.last().id(), where);
                GrantChain accepted = incoming.get(conflicting.last().group());
                possible(accepted != null
                        && !Arrays.equals(accepted.last().id(), conflicting.last().id()), where);
                return;
            default:
                throw new IllegalStateException("not replayed: " + entry.kind());
        }
    }

    private void replayAdmission(JournalEntry entry, byte[] body, String where)
            throws RecoveryException {
        possible(body.length == Integer.BYTES, where);
        long number = Integer.toUnsignedLong(ByteBuffer.wrap(body).getInt());
        TicketGroup group = manifest.groupOfTicket(number);
        identified(entry, Ticket.idOf(manifest, number), where);
        Holding holding = holdings.get(group.index());
        possible(holding != null, where);
        holdings.put(group.index(), holding.admit(group.positionOf(number)));
        admissions.add(number);
    }

    private void replayExport(JournalEntry entry, GrantChain chain, String where)
            throws RecoveryException, ProtocolException {
        Grant grant = chain.last();
        chain.verifyFor(manifest, grant.destination());
        identified(entry, grant.id(), where);
        Holding holding = holdings.get(grant.group());
        possible(holding != null && grant.source() == device, where);
        possible(Arrays.equals(holding.used().toByteArray(), grant.bitmap()), where);
        holdings.put(grant.group(), holding.relinquish());
        outgoing.put(grant.group(), chain);
    }

    private void replayImport(JournalEntry entry, GrantChain chain, String where)
            throws RecoveryException, ProtocolException {
        Grant grant = chain.last();
        chain.verifyFor(manifest, device);
        identified(entry, grant.id(), where);
        possible(!holdings.containsKey(grant.group()), where);
        possible(isRequested(grant), where);
        holdings.put(grant.group(),
                Holding.received(grant.group(), UsedBitmap.of(grant.bitmap())));
        incoming.put(grant.group(), chain);
    }

    private boolean isRequested(Grant grant) throws ProtocolException {
        for (Bytes envelope : requests) {
            TransferRequest request = TransferRequest.decode(envelope.toByteArray());
            if (request.group() == grant.group()
                    && request.source() == grant.source()
                    && Arrays.equals(request.nonce(), grant.nonce())) {
                return true;
            }
        }
        return false;
    }

    private void compare(Enrollment enrollment) throws RecoveryException, ProtocolException {
        same(enrollment.phase() == phase, "phase");
        same(records.admissions().equals(admissions), "admissions");

        Map<Long, Holding> storedHoldings = new HashMap<>();
        for (Holding holding : records.holdings()) {
            storedHoldings.put(holding.group(), holding);
        }
        same(storedHoldings.equals(holdings), "holdings");

        List<Bytes> storedRequests = new ArrayList<>();
        for (TransferRequest request : records.requests()) {
            storedRequests.add(Bytes.of(request.encoded()));
        }
        same(storedRequests.size() == requests.size() && storedRequests.containsAll(requests),
                "requests");

        same(records.outgoing().size() == outgoing.size(), "outgoing grants");
        for (OutgoingTransfer stored : records.outgoing()) {
            long group = stored.chain().last().group();
            same(sameChain(stored.chain(), outgoing.get(group)), "outgoing grants");
            Optional<Bytes> receipt = stored.receipt().map(r -> Bytes.of(r.encoded()));
            same(receipt.equals(Optional.ofNullable(receipts.get(group))), "stored receipts");
        }

        same(records.incoming().size() == incoming.size(), "incoming grants");
        for (IncomingTransfer stored : records.incoming()) {
            Grant grant = stored.chain().last();
            same(sameChain(stored.chain(), incoming.get(grant.group())), "incoming grants");
            stored.receipt().verify(manifest);
            same(stored.receipt().isFor(grant), "given receipts");
        }

        same(enrollment.finalHead().isPresent() == (phase == Phase.CLOSED), "final head");
        if (enrollment.finalHead().isPresent()) {
            FinalHead head = enrollment.finalHead().get();
            JournalEntry last = records.journal().get(records.journal().size() - 1);
            head.verify(manifest);
            same(head.device() == device && head.sequence() == last.sequence()
                    && head.digest().equals(last.digest()), "final head");
        }
    }

    private static boolean sameChain(GrantChain stored, GrantChain replayed) {
        return replayed != null && Arrays.equals(stored.encoded(), replayed.encoded());
    }

    private static void identified(JournalEntry entry, byte[] operationId, String where)
            throws RecoveryException {
        possible(entry.operationId().equals(Bytes.of(operationId)), where);
    }

    private static void possible(boolean condition, String where) throws RecoveryException {
        if (!condition) {
            throw new RecoveryException(Problem.BROKEN_JOURNAL, where);
        }
    }

    private static void same(boolean condition, String what) throws RecoveryException {
        if (!condition) {
            throw new RecoveryException(Problem.STATE_MISMATCH, what);
        }
    }
}
