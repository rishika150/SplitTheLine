package splittheline.core.scanner;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.PublicKey;
import java.security.SignatureException;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import splittheline.core.Bytes;
import splittheline.core.EventManifest;
import splittheline.core.EventStart;
import splittheline.core.FinalHead;
import splittheline.core.Grant;
import splittheline.core.GrantChain;
import splittheline.core.JournalEntry;
import splittheline.core.ProtocolException;
import splittheline.core.ProtocolException.Reason;
import splittheline.core.Receipt;
import splittheline.core.RecordSigner;
import splittheline.core.SignedGrant;
import splittheline.core.SignedManifest;
import splittheline.core.Ticket;
import splittheline.core.TicketGroup;
import splittheline.core.TransferRequest;
import splittheline.core.UsedBitmap;

/**
 * One device at one event. It answers commands from its own durable records and nothing else.
 *
 * <p>It keeps no mutable state in memory, so opening another one on the same store is a restart. For
 * every command it checks the message, then reads, decides, signs and writes in one transaction, and
 * answers only once that has been committed.
 */
public final class Scanner {
    private final ScannerStore store;
    private final RecordSigner signer;
    private final NonceSource nonces;
    private final FailureLog failures;
    private final EventManifest manifest;
    private final int device;

    private Scanner(
            ScannerStore store, RecordSigner signer, NonceSource nonces, FailureLog failures,
            Enrollment enrollment) {
        this.store = store;
        this.signer = withCheckedFailures(signer);
        this.nonces = nonces;
        this.failures = failures;
        this.manifest = enrollment.manifest().manifest();
        this.device = enrollment.device();
    }

    /**
     * Sets up an empty store. Repeating it with the same manifest changes nothing, however much has
     * happened since.
     *
     * <p>A store that has been erased looks empty. Only the organizer can refuse to enroll the same
     * device again.
     *
     * @param trustedIssuer the event key that the operator has compared with the organizer's
     */
    public static Decision enroll(
            ScannerStore store,
            byte[] signedManifest,
            PublicKey trustedIssuer,
            int device,
            PublicKey deviceKey,
            FailureLog failures) {
        SignedManifest signed;
        try {
            signed = SignedManifest.decode(signedManifest);
            signed.verify(trustedIssuer);
        } catch (ProtocolException e) {
            return Decision.of(Outcome.INVALID_MANIFEST, e);
        }
        if (!signed.manifest().enrolls(device, deviceKey)) {
            return Decision.of(Outcome.NOT_ENROLLED);
        }
        return settled(() -> store.write(tx -> enroll(tx, signed, device)), failures);
    }

    private static Decision enroll(StoreTransaction tx, SignedManifest signed, int device)
            throws StoreException {
        EventManifest manifest = signed.manifest();
        Optional<Enrollment> existing = tx.enrollment();
        if (existing.isPresent()) {
            boolean same = existing.get().device() == device && Arrays.equals(
                    existing.get().manifest().manifest().digest(), manifest.digest());
            return Decision.of(same ? Outcome.ALREADY_ENROLLED : Outcome.OTHER_ENROLLMENT);
        }
        tx.append(JournalEntry.after(null, manifest, device, JournalEntry.Kind.ENROLLED,
                manifest.digest(), new byte[0]));
        tx.insertEnrollment(new Enrollment(signed, device, Phase.READY, Optional.empty()));
        for (TicketGroup group : manifest.groups()) {
            if (group.owner() == device) {
                tx.insertHolding(Holding.received(group.index(), UsedBitmap.empty()));
            }
        }
        return Decision.of(Outcome.ENROLLED);
    }

    /** Continues from the stored records, or refuses to if they are damaged. */
    public static Scanner open(
            ScannerStore store, RecordSigner signer, NonceSource nonces, FailureLog failures)
            throws RecoveryException {
        try {
            Enrollment enrollment = Recovery.check(store.read(Records::load));
            return new Scanner(store, signer, nonces, failures, enrollment);
        } catch (StoreException e) {
            throw new RecoveryException(RecoveryException.Problem.UNREADABLE, e.getMessage(), e);
        }
    }

    public Decision execute(Command command) {
        if (command instanceof Command.Admit) {
            return admit(((Command.Admit) command).ticket());
        }
        // Repeating any other command returns what was stored the first time.
        return settled(() -> run(command), failures);
    }

    private Decision run(Command command) throws StoreException {
        if (command instanceof Command.Start) {
            return start(((Command.Start) command).startRecord());
        } else if (command instanceof Command.Request) {
            return request(((Command.Request) command).group(),
                    ((Command.Request) command).source());
        } else if (command instanceof Command.Export) {
            return export(((Command.Export) command).request());
        } else if (command instanceof Command.Import) {
            return importGrant(((Command.Import) command).grantChain());
        } else if (command instanceof Command.Acknowledge) {
            return acknowledge(((Command.Acknowledge) command).receipt());
        } else if (command instanceof Command.Close) {
            return close();
        }
        throw new IllegalArgumentException("not a command: " + command);
    }

    private Decision start(Bytes startRecord) throws StoreException {
        EventStart start;
        try {
            start = EventStart.decode(startRecord.toByteArray());
            start.verify(manifest);
        } catch (ProtocolException e) {
            return invalid(e);
        }
        return store.write(tx -> {
            Phase phase = tx.phase();
            if (phase != Phase.READY) {
                return Decision.of(
                        phase == Phase.OPEN ? Outcome.ALREADY_OPEN : Outcome.EVENT_CLOSED);
            }
            append(tx, JournalEntry.Kind.OPENED, manifest.digest(), start.encoded());
            tx.open();
            return Decision.of(Outcome.OPENED);
        });
    }

    private Decision admit(Bytes envelope) {
        Ticket ticket;
        try {
            ticket = Ticket.decode(envelope.toByteArray());
            ticket.verify(manifest);
        } catch (ProtocolException e) {
            return Decision.of(e.reason() == Reason.WRONG_MANIFEST
                    ? Outcome.WRONG_EVENT : Outcome.INVALID_TICKET, e);
        }
        long number = ticket.number();
        TicketGroup group = manifest.groupOfTicket(number);
        Outcome outcome;
        try {
            outcome = store.write(tx -> admit(tx, number, group));
        } catch (CommitUncertainException e) {
            failures.record(Outcome.OUTCOME_UNCERTAIN, e);
            outcome = afterUncertainAdmission(number);
        } catch (StoreException e) {
            failures.record(Outcome.STORAGE_FAILURE, e);
            outcome = Outcome.STORAGE_FAILURE;
        }
        return Decision.of(outcome, group).forTicket(number);
    }

    private Outcome admit(StoreTransaction tx, long number, TicketGroup group)
            throws StoreException {
        Optional<Holding> holding = tx.holding(group.index());
        boolean requested = !holding.isPresent() && isRequested(tx, group.index());
        Outcome outcome = Rules.admit(tx.phase(), holding, tx.outgoing(group.index()), requested,
                group.positionOf(number));
        if (outcome == Outcome.ADMITTED) {
            JournalEntry entry = append(tx, JournalEntry.Kind.ADMITTED,
                    Ticket.idOf(manifest, number),
                    ByteBuffer.allocate(Integer.BYTES).putInt((int) number).array());
            tx.insertAdmission(number, entry.sequence());
            tx.updateHolding(holding.get(), holding.get().admit(group.positionOf(number)));
        }
        return outcome;
    }

    /**
     * Finding the ticket on record does not show that this scan put it there, since another one may
     * have. So this never admits. It only says whether scanning again could.
     */
    private Outcome afterUncertainAdmission(long number) {
        try {
            return store.read(tx -> tx.isAdmitted(number))
                    ? Outcome.OUTCOME_UNCERTAIN : Outcome.STORAGE_FAILURE;
        } catch (StoreException e) {
            failures.record(Outcome.OUTCOME_UNCERTAIN, e);
            return Outcome.OUTCOME_UNCERTAIN;
        }
    }

    private Decision request(long index, int source) throws StoreException {
        if (!manifest.hasGroup(index)) {
            return Decision.of(Outcome.NOT_ELIGIBLE);
        }
        TicketGroup group = manifest.group(index);
        return store.write(tx -> {
            Optional<TransferRequest> saved = tx.request(index, source);
            Outcome outcome = Rules.request(
                    tx.phase(), manifest, device, index, source, tx.holding(index), saved);
            if (outcome == Outcome.ALREADY_REQUESTED) {
                return Decision.of(outcome, group).showing(saved.get().encoded());
            }
            if (outcome != Outcome.REQUESTED) {
                return Decision.of(outcome, group);
            }
            TransferRequest request;
            try {
                request = TransferRequest.create(
                        manifest, index, source, device, nonces.next(), signer);
                request.verify(manifest);
            } catch (GeneralSecurityException | ProtocolException e) {
                return signingFailed(e).about(group);
            }
            append(tx, JournalEntry.Kind.REQUESTED, request.id(), request.encoded());
            tx.insertRequest(request);
            return Decision.of(outcome, group).showing(request.encoded());
        });
    }

    private Decision export(Bytes envelope) throws StoreException {
        TransferRequest request;
        try {
            request = TransferRequest.decode(envelope.toByteArray());
            request.verify(manifest);
        } catch (ProtocolException e) {
            return invalid(e);
        }
        TicketGroup group = manifest.group(request.group());
        if (request.source() != device) {
            return Decision.of(Outcome.NOT_FOR_THIS_DEVICE, group);
        }
        return store.write(tx -> {
            Optional<OutgoingTransfer> outgoing = tx.outgoing(group.index());
            Optional<Holding> holding = tx.holding(group.index());
            Optional<IncomingTransfer> incoming = tx.incoming(group.index());
            Outcome outcome =
                    Rules.export(tx.phase(), manifest, request, holding, incoming, outgoing);
            if (outcome == Outcome.ALREADY_EXPORTED) {
                return Decision.of(outcome, group).showing(outgoing.get().chain().encoded());
            }
            if (outcome != Outcome.EXPORTED) {
                return Decision.of(outcome, group);
            }
            GrantChain chain;
            try {
                chain = newGrant(request, holding.get(), incoming);
                // The recipient will make the same check. A grant that fails it would strand the
                // group, because giving the group up cannot be undone.
                chain.verifyFor(manifest, request.recipient());
            } catch (GeneralSecurityException | ProtocolException e) {
                return signingFailed(e).about(group);
            }
            append(tx, JournalEntry.Kind.EXPORTED, chain.last().id(), chain.encoded());
            tx.updateHolding(holding.get(), holding.get().relinquish());
            tx.insertOutgoing(chain);
            return Decision.of(outcome, group).showing(chain.encoded());
        });
    }

    private GrantChain newGrant(
            TransferRequest request, Holding holding, Optional<IncomingTransfer> incoming)
            throws GeneralSecurityException, ProtocolException {
        GrantChain history = incoming.map(IncomingTransfer::chain).orElse(null);
        Grant grant = Grant.create(
                manifest.digest(),
                holding.group(),
                history == null ? 1 : history.hops().size() + 1,
                device,
                request.recipient(),
                request.nonce(),
                history == null ? new byte[Grant.DIGEST_SIZE] : history.last().id(),
                holding.used().toByteArray());
        SignedGrant signed = SignedGrant.sign(grant, signer);
        return history == null ? GrantChain.of(signed) : history.then(signed);
    }

    private Decision importGrant(Bytes envelope) throws StoreException {
        GrantChain chain;
        try {
            chain = GrantChain.decode(envelope.toByteArray());
        } catch (ProtocolException e) {
            return invalid(e);
        }
        Grant grant = chain.last();
        try {
            chain.verifyFor(manifest, device);
        } catch (ProtocolException e) {
            // The recipient is checked last, so by then the grant is known to be valid.
            return e.reason() == Reason.WRONG_RECIPIENT
                    ? Decision.of(Outcome.NOT_FOR_THIS_DEVICE, e).about(manifest.group(grant.group()))
                    : invalid(e);
        }
        TicketGroup group = manifest.group(grant.group());
        return store.write(tx -> {
            Optional<IncomingTransfer> earlier = tx.incoming(group.index());
            Outcome outcome = Rules.receive(tx.phase(), grant, earlier,
                    tx.request(group.index(), grant.source()));
            if (outcome == Outcome.ALREADY_IMPORTED) {
                return Decision.of(outcome, group).showing(earlier.get().receipt().encoded());
            }
            if (outcome == Outcome.CONFLICTING_GRANT
                    && !tx.hasEntry(JournalEntry.Kind.CONFLICT, grant.id())) {
                append(tx, JournalEntry.Kind.CONFLICT, grant.id(), chain.encoded());
            }
            if (outcome != Outcome.IMPORTED) {
                return Decision.of(outcome, group);
            }
            Receipt receipt;
            UsedBitmap used;
            try {
                used = UsedBitmap.of(grant.bitmap());
                receipt = Receipt.create(grant, signer);
                receipt.verify(manifest);
            } catch (GeneralSecurityException | ProtocolException e) {
                return signingFailed(e).about(group);
            }
            append(tx, JournalEntry.Kind.IMPORTED, grant.id(), chain.encoded());
            tx.insertHolding(Holding.received(group.index(), used));
            tx.insertIncoming(new IncomingTransfer(chain, receipt));
            return Decision.of(outcome, group).showing(receipt.encoded());
        });
    }

    private Decision acknowledge(Bytes envelope) throws StoreException {
        Receipt receipt;
        try {
            receipt = Receipt.decode(envelope.toByteArray());
            receipt.verify(manifest);
        } catch (ProtocolException e) {
            return invalid(e);
        }
        TicketGroup group = manifest.group(receipt.group());
        return store.write(tx -> {
            Outcome outcome =
                    Rules.acknowledge(tx.phase(), receipt, tx.outgoing(group.index()));
            if (outcome == Outcome.ACKNOWLEDGED) {
                append(tx, JournalEntry.Kind.ACKNOWLEDGED, receipt.grantId(), receipt.encoded());
                tx.acknowledge(group.index(), receipt);
            }
            return Decision.of(outcome, group);
        });
    }

    private Decision close() throws StoreException {
        return store.write(tx -> {
            Outcome outcome = Rules.close(tx.phase(), hasOutstandingRequest(tx));
            if (outcome == Outcome.ALREADY_CLOSED) {
                return Decision.of(outcome).showing(savedHead(tx).encoded());
            }
            if (outcome != Outcome.CLOSED) {
                return Decision.of(outcome);
            }
            JournalEntry last = next(tx, JournalEntry.Kind.CLOSED, manifest.digest(), new byte[0]);
            FinalHead head;
            try {
                head = FinalHead.create(manifest, device, last, signer);
                head.verify(manifest);
            } catch (GeneralSecurityException | ProtocolException e) {
                return signingFailed(e);
            }
            tx.append(last);
            tx.close(head);
            return Decision.of(outcome).showing(head.encoded());
        });
    }

    /** This device's own view, from one consistent state. */
    public LocalSnapshot snapshot() throws StoreException {
        return store.read(tx -> SnapshotReader.read(tx, manifest));
    }

    /** Committed entries with a higher sequence, in order. */
    public List<JournalEntry> journalAfter(long sequence) throws StoreException {
        return store.read(tx -> tx.entriesAfter(sequence));
    }

    public EventManifest manifest() {
        return manifest;
    }

    public int device() {
        return device;
    }

    private JournalEntry append(
            StoreTransaction tx, JournalEntry.Kind kind, byte[] operationId, byte[] body)
            throws StoreException {
        JournalEntry entry = next(tx, kind, operationId, body);
        tx.append(entry);
        return entry;
    }

    private JournalEntry next(
            StoreTransaction tx, JournalEntry.Kind kind, byte[] operationId, byte[] body)
            throws StoreException {
        JournalEntry last = tx.lastEntry().orElseThrow(
                () -> new StoreException("the journal is empty"));
        return JournalEntry.after(last, manifest, device, kind, operationId, body);
    }

    private static boolean isRequested(StoreTransaction tx, long group) throws StoreException {
        for (TransferRequest request : tx.requests()) {
            if (request.group() == group) {
                return true;
            }
        }
        return false;
    }

    /** A request is settled once its group has arrived, from whichever device. */
    private static boolean hasOutstandingRequest(StoreTransaction tx) throws StoreException {
        for (TransferRequest request : tx.requests()) {
            if (!tx.holding(request.group()).isPresent()) {
                return true;
            }
        }
        return false;
    }

    private static FinalHead savedHead(StoreTransaction tx) throws StoreException {
        return tx.enrollment().flatMap(Enrollment::finalHead).orElseThrow(
                () -> new StoreException("closed without a saved final head"));
    }

    private static Decision invalid(ProtocolException e) {
        return Decision.of(e.reason() == Reason.WRONG_MANIFEST
                ? Outcome.WRONG_EVENT : Outcome.INVALID_MESSAGE, e);
    }

    private Decision signingFailed(Exception e) {
        failures.record(Outcome.SIGNING_FAILED, e);
        return e instanceof ProtocolException
                ? Decision.of(Outcome.SIGNING_FAILED, (ProtocolException) e)
                : Decision.of(Outcome.SIGNING_FAILED);
    }

    /** Hardware-backed keys can also fail with unchecked exceptions. */
    private static RecordSigner withCheckedFailures(RecordSigner signer) {
        return record -> {
            byte[] signature;
            try {
                signature = signer.sign(record);
            } catch (RuntimeException e) {
                throw new SignatureException("the signer failed", e);
            }
            if (signature == null) {
                throw new SignatureException("the signer returned nothing");
            }
            return signature;
        };
    }

    private interface Operation {
        Decision run() throws StoreException;
    }

    /**
     * Runs an operation that is safe to repeat. After an uncertain commit, running it again either
     * finds the stored result or does the work that was lost.
     */
    private static Decision settled(Operation operation, FailureLog failures) {
        try {
            return operation.run();
        } catch (CommitUncertainException first) {
            failures.record(Outcome.OUTCOME_UNCERTAIN, first);
            try {
                return operation.run();
            } catch (StoreException second) {
                failures.record(Outcome.OUTCOME_UNCERTAIN, second);
                return Decision.of(Outcome.OUTCOME_UNCERTAIN);
            }
        } catch (StoreException e) {
            failures.record(Outcome.STORAGE_FAILURE, e);
            return Decision.of(Outcome.STORAGE_FAILURE);
        }
    }
}
