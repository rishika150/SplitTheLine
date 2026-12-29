package splittheline.simulator;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import splittheline.core.Bytes;
import splittheline.core.EventManifest;
import splittheline.core.EventStart;
import splittheline.core.FinalHead;
import splittheline.core.GrantChain;
import splittheline.core.JournalEntry;
import splittheline.core.ProtocolException;
import splittheline.core.Receipt;
import splittheline.core.Ticket;
import splittheline.core.TransferRequest;
import splittheline.reconciliation.Reconciliation;
import splittheline.reconciliation.Report;

/**
 * What the simulated venue server has: the manifest, and the journals that scanners chose to send. It
 * checks each upload, keeps it, and compares the journals the way the organizer's service does. It has no
 * say in who holds a group. Immutable, so that the history can keep every state of it.
 */
final class EvidenceInbox {
    /** @param finalHead the device's signature over the end of its journal, if it has closed */
    record DeviceEvidence(List<JournalEntry> entries, Optional<FinalHead> finalHead) {
        DeviceEvidence {
            entries = List.copyOf(entries);
        }
    }

    static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        RejectedException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private static final DeviceEvidence NOTHING = new DeviceEvidence(List.of(), Optional.empty());

    private final EventManifest manifest;
    private final Map<Integer, DeviceEvidence> received;
    /** Worked out when somebody asks. Two threads could only come to the same result. */
    private Report.Status status;

    EvidenceInbox(EventManifest manifest) {
        this(manifest, Map.of());
    }

    private EvidenceInbox(EventManifest manifest, Map<Integer, DeviceEvidence> received) {
        this.manifest = manifest;
        this.received = received;
    }

    DeviceEvidence from(int device) {
        return received.getOrDefault(device, NOTHING);
    }

    /** Whether the journals add up, going by nothing but what is here. */
    Report.Status status() {
        if (status == null) {
            Map<Integer, splittheline.reconciliation.DeviceEvidence> evidence = new HashMap<>();
            received.forEach((device, one) -> evidence.put(device,
                    new splittheline.reconciliation.DeviceEvidence(
                            one.entries(), one.finalHead().stream().toList())));
            status = Reconciliation.of(manifest, evidence).status();
        }
        return status;
    }

    /** The inbox with further entries of one journal, which must follow the ones already here. */
    EvidenceInbox with(int device, List<JournalEntry> more, Optional<Bytes> signedHead)
            throws RejectedException {
        List<JournalEntry> entries = new ArrayList<>(from(device).entries());
        Optional<FinalHead> head = from(device).finalHead();
        try {
            for (JournalEntry entry : more) {
                JournalEntry last = entries.isEmpty() ? null : entries.get(entries.size() - 1);
                if (head.isPresent() || !entry.follows(last, manifest, device)) {
                    throw new RejectedException("an entry does not follow the last one", null);
                }
                verify(entry);
                entries.add(entry);
            }
            if (signedHead.isPresent()) {
                head = Optional.of(verifiedHead(device, signedHead.get(), entries));
            }
        } catch (ProtocolException | IllegalArgumentException e) {
            throw new RejectedException("a signed message does not verify", e);
        }
        Map<Integer, DeviceEvidence> next = new HashMap<>(received);
        next.put(device, new DeviceEvidence(entries, head));
        return new EvidenceInbox(manifest, Map.copyOf(next));
    }

    private void verify(JournalEntry entry) throws ProtocolException, RejectedException {
        byte[] body = entry.body().toByteArray();
        switch (entry.kind()) {
            case OPENED -> EventStart.decode(body).verify(manifest);
            case ADMITTED -> {
                if (!entry.operationId().equals(Bytes.of(Ticket.idOf(manifest, ticketIn(entry))))) {
                    throw new RejectedException("an admission does not match its ticket", null);
                }
            }
            case REQUESTED -> TransferRequest.decode(body).verify(manifest);
            case EXPORTED, IMPORTED, CONFLICT -> {
                GrantChain chain = GrantChain.decode(body);
                chain.verifyFor(manifest, chain.last().destination());
            }
            case ACKNOWLEDGED -> Receipt.decode(body).verify(manifest);
            case ENROLLED, CLOSED -> { }
        }
    }

    private FinalHead verifiedHead(int device, Bytes signed, List<JournalEntry> entries)
            throws ProtocolException, RejectedException {
        FinalHead head = FinalHead.decode(signed.toByteArray());
        head.verify(manifest);
        JournalEntry last = entries.isEmpty() ? null : entries.get(entries.size() - 1);
        if (last == null || head.device() != device || head.sequence() != last.sequence()
                || !head.digest().equals(last.digest())) {
            throw new RejectedException("the final head is not for this journal", null);
        }
        return head;
    }

    static long ticketIn(JournalEntry admission) {
        return Integer.toUnsignedLong(ByteBuffer.wrap(admission.body().toByteArray()).getInt());
    }
}
