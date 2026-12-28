package splittheline.core.scanner;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import splittheline.core.Bytes;
import splittheline.core.EventManifest;
import splittheline.core.JournalEntry;
import splittheline.core.TransferRequest;
import splittheline.core.scanner.LocalSnapshot.GroupView;
import splittheline.core.scanner.LocalSnapshot.Message;
import splittheline.core.scanner.LocalSnapshot.Status;

/** Puts together a device's own view from one transaction. */
final class SnapshotReader {
    private final StoreTransaction tx;
    private final EventManifest manifest;
    private final List<TransferRequest> requests;

    private SnapshotReader(StoreTransaction tx, EventManifest manifest) throws StoreException {
        this.tx = tx;
        this.manifest = manifest;
        this.requests = tx.requests();
    }

    static LocalSnapshot read(StoreTransaction tx, EventManifest manifest) throws StoreException {
        return new SnapshotReader(tx, manifest).snapshot();
    }

    private LocalSnapshot snapshot() throws StoreException {
        Enrollment enrollment = tx.enrollment().orElseThrow(
                () -> new StoreException("there is no enrollment"));
        JournalEntry last = tx.lastEntry().orElseThrow(
                () -> new StoreException("the journal is empty"));
        List<Long> admissions = tx.admissions();
        return new LocalSnapshot(
                manifest.eventId(),
                enrollment.device(),
                enrollment.phase(),
                groups(),
                admissions.isEmpty()
                        ? Optional.empty()
                        : Optional.of(admissions.get(admissions.size() - 1)),
                last.sequence(),
                last.digest(),
                enrollment.finalHead().map(head -> Bytes.of(head.encoded())));
    }

    private List<GroupView> groups() throws StoreException {
        TreeSet<Long> known = new TreeSet<>();
        for (TransferRequest request : requests) {
            known.add(request.group());
        }
        for (Holding holding : tx.holdings()) {
            known.add(holding.group());
        }
        List<GroupView> groups = new ArrayList<>();
        for (long group : known) {
            Optional<Holding> holding = tx.holding(group);
            groups.add(holding.isPresent() ? held(holding.get()) : requested(group));
        }
        return groups;
    }

    private GroupView requested(long group) {
        List<Message> messages = new ArrayList<>();
        for (TransferRequest request : requests) {
            if (request.group() == group) {
                messages.add(new Message(Message.Type.REQUEST, request.source(),
                        Bytes.of(request.encoded())));
            }
        }
        return new GroupView(manifest.group(group), Status.REQUESTED, Optional.empty(), messages);
    }

    private GroupView held(Holding holding) throws StoreException {
        List<Message> messages = new ArrayList<>();
        tx.incoming(holding.group()).ifPresent(incoming -> messages.add(new Message(
                Message.Type.RECEIPT, incoming.chain().last().source(),
                Bytes.of(incoming.receipt().encoded()))));
        Status status = Status.ACTIVE;
        if (!holding.live()) {
            OutgoingTransfer outgoing = tx.outgoing(holding.group()).orElseThrow(
                    () -> new StoreException("group was given up without a saved grant"));
            status = outgoing.receipt().isPresent()
                    ? Status.SENT_CONFIRMED : Status.SENT_UNCONFIRMED;
            if (status == Status.SENT_UNCONFIRMED) {
                messages.add(new Message(Message.Type.GRANT,
                        outgoing.chain().last().destination(),
                        Bytes.of(outgoing.chain().encoded())));
            }
        }
        return new GroupView(manifest.group(holding.group()), status,
                Optional.of(holding.used()), messages);
    }
}
