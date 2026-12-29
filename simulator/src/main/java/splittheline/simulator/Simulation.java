package splittheline.simulator;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import splittheline.core.Bytes;
import splittheline.core.EventManifest;
import splittheline.core.GrantChain;
import splittheline.core.JournalEntry;
import splittheline.core.ProtocolException;
import splittheline.core.SignedGrant;
import splittheline.core.TicketGroup;
import splittheline.core.scanner.Command;
import splittheline.core.scanner.Decision;
import splittheline.core.scanner.LocalSnapshot;
import splittheline.core.scanner.LocalSnapshot.GroupView;
import splittheline.core.scanner.LocalSnapshot.Status;
import splittheline.core.scanner.Outcome;
import splittheline.core.scanner.RecoveryException;
import splittheline.core.scanner.ScannerStore;
import splittheline.core.scanner.StoreException;
import splittheline.simulator.CorrectnessMonitor.Entry;
import splittheline.simulator.CorrectnessMonitor.GroupState;
import splittheline.simulator.CorrectnessMonitor.Observation;
import splittheline.simulator.CorrectnessMonitor.ScannerState;
import splittheline.simulator.Message.Attempt;
import splittheline.simulator.Message.Result;
import splittheline.simulator.SimulatorException.Code;
import splittheline.simulator.StepRecord.Observed;
import splittheline.simulator.TraceEvent.Kind;

/**
 * The world around the scanners. It hands them commands, carries their messages, cuts them off,
 * restarts them and writes down what can be observed. It never decides about a ticket or a transfer:
 * every answer in the trace is one that a scanner's engine gave.
 */
final class Simulation implements AutoCloseable {
    static final String NOT_HELD = "NOT_HELD";
    static final int LONGEST_DELAY = 20;

    /** Thrown when the simulator itself fails. The simulation cannot continue after that. */
    static final class BrokenException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        BrokenException(Throwable cause) {
            super(cause);
        }
    }

    private final String runId;
    private final Path directory;
    private final Diagnostics diagnostics;
    private final SyntheticEvent event = new SyntheticEvent();
    private final EventManifest manifest = event.manifest();
    private final Map<Integer, VirtualScanner> scanners = new TreeMap<>();

    private final Trace trace = new Trace();
    private final List<StepRecord> history = new ArrayList<>();
    private final Transport transport = new Transport();
    private final Forger forger = new Forger(event);
    private final List<Forgery.Shown> forged = new ArrayList<>();
    private final Map<Integer, Observed> observed = new TreeMap<>();
    private final Map<Integer, List<JournalEntry>> journals = new HashMap<>();
    private final Map<Integer, Integer> startedAfter = new HashMap<>();
    private final Map<String, List<String>> paths = new HashMap<>();
    private final CorrectnessMonitor monitor;
    private EvidenceInbox inbox = new EvidenceInbox(manifest);
    private CorrectnessMonitor.Report report;
    private int step;

    /**
     * Enrolls every scanner on storage of its own.
     *
     * @param directory empty, and deleted when the simulation is closed
     * @param storage wraps each scanner's store, so that tests can make one fail
     */
    Simulation(
            String runId, Path directory, Diagnostics diagnostics,
            Map<String, UnaryOperator<ScannerStore>> storage) {
        this.runId = runId;
        this.directory = directory;
        this.diagnostics = diagnostics;
        Map<String, String> firstOwners = new HashMap<>();
        for (TicketGroup group : manifest.groups()) {
            firstOwners.put(group.label(), SyntheticEvent.nameOf(group.owner()));
        }
        this.monitor = new CorrectnessMonitor(manifest.maxTransfers(), firstOwners);
        try {
            for (int id = 1; id <= manifest.devices().size(); id++) {
                enroll(id, storage.getOrDefault(
                        SyntheticEvent.nameOf(id), UnaryOperator.identity()));
            }
            observe(null, null, null);
            record(null);
        } catch (StoreException | RecoveryException | RuntimeException e) {
            close();
            throw new BrokenException(e);
        }
    }

    private void enroll(int id, UnaryOperator<ScannerStore> storage)
            throws StoreException, RecoveryException {
        String name = SyntheticEvent.nameOf(id);
        VirtualScanner scanner = new VirtualScanner(id, directory.resolve("scanner-" + id + ".db"),
                event, (failure, cause) ->
                        diagnostics.failed(runId, name, failure.name(), cause), storage);
        scanners.put(id, scanner);
        journals.put(id, new ArrayList<>());
        startedAfter.put(id, 0);
        scanner.enroll();
        refresh(scanner);
        trace.add(step, Kind.SCANNER_ENROLLED).scanner(name).outcome(Outcome.ENROLLED)
                .journaled(1L).seenBy(name, TraceEvent.SERVER);
    }

    /** Carries out one action, or refuses it without having changed anything. */
    void perform(Action action) {
        obstacle(action).ifPresent(obstacle -> {
            throw SimulatorException.notPossible(obstacle);
        });
        step++;
        try {
            carryOut(action);
            showDueMessages();
        } catch (StoreException | IOException | ProtocolException | RuntimeException e) {
            throw new BrokenException(e);
        }
        record(action);
    }

    private void carryOut(Action action) throws StoreException, IOException, ProtocolException {
        switch (action) {
            case Action.OpenEvent open -> openEvent();
            case Action.Scan scan -> scan(scanner(scan.scanner()), scan.ticket());
            case Action.RequestTransfer request -> requestTransfer(scanner(request.scanner()),
                    group(request.group()), scanner(request.from()));
            case Action.CommitTransfer commit ->
                    commitTransfer(scanner(commit.scanner()), message(commit.message()));
            case Action.Deliver deliver -> deliver(message(deliver.message()), reader(deliver));
            case Action.ShowForged show -> showForged(scanner(show.scanner()), show);
            case Action.Drop drop -> drop(message(drop.message()));
            case Action.Delay delay -> delay(message(delay.message()), delay.actions());
            case Action.Disconnect cut -> connect(scanner(cut.scanner()), false);
            case Action.Reconnect restore -> connect(scanner(restore.scanner()), true);
            case Action.Restart restart -> restart(scanner(restart.scanner()));
            case Action.PowerOff off -> powerOff(scanner(off.scanner()));
            case Action.PowerOn on -> start(scanner(on.scanner()), Kind.SCANNER_RESTORED);
            case Action.Lose lose -> lose(scanner(lose.scanner()));
            case Action.Close close -> closeEvent(scanner(close.scanner()));
            case Action.Upload upload -> upload(scanner(upload.scanner()));
        }
    }

    /** What stands in the way of an action. Fails if the action makes no sense in any situation. */
    Optional<Obstacle> obstacle(Action action) {
        return switch (action) {
            case Action.OpenEvent open -> Optional.empty();
            case Action.Scan scan -> {
                if (!manifest.hasTicket(scan.ticket())) {
                    throw invalid("tickets are numbered from 1 to " + manifest.ticketCount());
                }
                yield notRunning(scanner(scan.scanner()));
            }
            case Action.RequestTransfer request -> {
                group(request.group());
                scanner(request.from());
                yield notRunning(scanner(request.scanner()));
            }
            case Action.CommitTransfer commit -> {
                VirtualScanner scanner = scanner(commit.scanner());
                if (message(commit.message()).type() != Message.Type.REQUEST) {
                    yield Optional.of(Obstacle.NOT_A_REQUEST);
                }
                yield notRunning(scanner).or(() -> when(
                        !scanner.requestsRead().containsKey(commit.message()),
                        Obstacle.REQUEST_NOT_READ));
            }
            case Action.Deliver deliver -> {
                VirtualScanner reader = reader(deliver);
                Message message = message(deliver.message());
                yield when(reader.id() == message.from(), Obstacle.SAME_SCANNER)
                        .or(() -> cannotShow(message))
                        .or(() -> when(!reader.isRunning(), Obstacle.RECIPIENT_CANNOT_READ));
            }
            case Action.ShowForged show -> {
                if (show.ticket() != null && !manifest.hasTicket(show.ticket())) {
                    throw invalid("tickets are numbered from 1 to " + manifest.ticketCount());
                }
                VirtualScanner scanner = scanner(show.scanner());
                TicketGroup group = show.group() == null ? null : group(show.group());
                yield notRunning(scanner)
                        .or(() -> when(show.forgery().needsGrant() && lastGrant(group) == null,
                                Obstacle.NO_GRANT_YET))
                        // It would be kept as evidence of a dishonest device. That is another story.
                        .or(() -> when(show.forgery() == Forgery.GRANT_NOT_ASKED_FOR
                                        && hasImported(scanner, group),
                                Obstacle.GRANT_ACCEPTED_ALREADY));
            }
            case Action.Drop drop -> cannotShow(message(drop.message()));
            case Action.Delay delay -> {
                message(delay.message());
                if (delay.actions() < 1 || delay.actions() > LONGEST_DELAY) {
                    throw invalid("a delay takes 1 to " + LONGEST_DELAY + " actions");
                }
                yield Optional.empty();
            }
            case Action.Disconnect cut -> notRunning(scanner(cut.scanner())).or(() -> when(
                    !scanner(cut.scanner()).isConnected(), Obstacle.ALREADY_DISCONNECTED));
            case Action.Reconnect restore -> notRunning(scanner(restore.scanner())).or(() -> when(
                    scanner(restore.scanner()).isConnected(), Obstacle.ALREADY_CONNECTED));
            case Action.Restart restart -> notRunning(scanner(restart.scanner()));
            case Action.PowerOff off -> notRunning(scanner(off.scanner()));
            case Action.PowerOn on -> {
                VirtualScanner scanner = scanner(on.scanner());
                yield when(scanner.isRunning(), Obstacle.SCANNER_RUNNING).or(() -> when(
                        scanner.power() == VirtualScanner.Power.LOST, Obstacle.SCANNER_LOST));
            }
            case Action.Lose lose -> when(scanner(lose.scanner()).power()
                    == VirtualScanner.Power.LOST, Obstacle.SCANNER_LOST);
            case Action.Close close -> notRunning(scanner(close.scanner()));
            case Action.Upload upload -> notRunning(scanner(upload.scanner())).or(() -> when(
                    !scanner(upload.scanner()).isConnected(), Obstacle.NOT_CONNECTED));
        };
    }

    private void openEvent() throws StoreException {
        for (VirtualScanner scanner : scanners.values()) {
            if (scanner.isRunning() && scanner.isConnected()) {
                Answer answer = ask(scanner, null, new Command.Start(event.start()));
                trace.add(step, Kind.EVENT_OPENED).scanner(scanner.name())
                        .outcome(answer.outcome()).journaled(answer.journaled())
                        .seenBy(scanner.name(), TraceEvent.SERVER);
            }
        }
        observe(null, null, null);
    }

    private void scan(VirtualScanner scanner, long ticket) throws StoreException {
        TicketGroup group = manifest.groupOfTicket(ticket);
        Answer answer = ask(scanner, group, new Command.Admit(event.ticket(ticket)));
        boolean admitted = answer.decision().admits();
        Kind kind = admitted ? Kind.SCAN_ADMITTED
                : answer.outcome().kind() == Outcome.Kind.FAILED
                        ? Kind.SCAN_FAILED : Kind.SCAN_REJECTED;
        describe(kind, scanner, group, answer).ticket(ticket).seenBy(scanner.name());
        observe(group.label(),
                admitted ? new Entry(scanner.name(), group.label(), ticket) : null, null);
    }

    /** The engine gets the record like any other one. Nothing tells it that this one is not genuine. */
    private void showForged(VirtualScanner scanner, Action.ShowForged show) throws StoreException {
        Forgery forgery = show.forgery();
        boolean isTicket = forgery.kind() == Forgery.Kind.TICKET;
        TicketGroup group =
                isTicket ? manifest.groupOfTicket(show.ticket()) : group(show.group());
        Message genuine = lastGrant(group);
        Bytes bytes = isTicket ? forger.ticket(forgery, show.ticket()) : forger.code(forgery,
                group.index(), scanner.id(), genuine == null ? null : genuine.bytes());
        Trace.Entry shown = trace.add(step, Kind.FORGERY_SHOWN).scanner(scanner.name())
                .group(group.label()).reason(forgery.name());
        if (isTicket) {
            shown.ticket(show.ticket());
        }
        int cause = shown.seenByObserverOnly();
        Answer answer = ask(scanner, group, switch (forgery.kind()) {
            case TICKET -> new Command.Admit(bytes);
            case REQUEST -> new Command.Export(bytes);
            case GRANT -> new Command.Import(bytes);
            case RECEIPT -> new Command.Acknowledge(bytes);
        });
        boolean done = answer.outcome().kind() == Outcome.Kind.DONE;
        Kind kind = switch (forgery.kind()) {
            case TICKET -> done ? Kind.SCAN_ADMITTED : Kind.SCAN_REJECTED;
            case REQUEST -> done ? Kind.GRANT_COMMITTED : Kind.TRANSFER_REFUSED;
            case GRANT -> done ? Kind.GRANT_IMPORTED : Kind.GRANT_REFUSED;
            case RECEIPT -> done ? Kind.RECEIPT_RECEIVED : Kind.RECEIPT_REFUSED;
        };
        Trace.Entry entry = describe(kind, scanner, group, answer).causedBy(cause);
        if (isTicket) {
            entry.ticket(show.ticket());
        }
        entry.seenBy(scanner.name());
        forged.add(new Forgery.Shown(forgery, scanner.id(), bytes, step, cause));
        // The monitor would notice if it had changed anything at this scanner.
        observe(group.label(), isTicket && done
                ? new Entry(scanner.name(), group.label(), show.ticket()) : null, scanner.name());
    }

    private Message lastGrant(TicketGroup group) {
        return transport.all().stream().filter(message -> message.type() == Message.Type.GRANT
                && message.group() == group.index()).reduce((first, last) -> last).orElse(null);
    }

    private boolean hasImported(VirtualScanner scanner, TicketGroup group) {
        return journals.get(scanner.id()).stream()
                .filter(entry -> entry.kind() == JournalEntry.Kind.IMPORTED)
                .anyMatch(entry -> Projection.chainIn(entry).last().group() == group.index());
    }

    private void requestTransfer(VirtualScanner scanner, TicketGroup group, VirtualScanner from)
            throws StoreException {
        Answer answer = ask(scanner, group, new Command.Request(group.index(), from.id()));
        Kind kind = switch (answer.outcome().kind()) {
            case DONE -> Kind.TRANSFER_REQUESTED;
            case REPEATED -> Kind.REQUEST_SHOWN_AGAIN;
            case REFUSED, FAILED -> Kind.REQUEST_REFUSED;
        };
        String id = idFor(answer);
        int sequence = describe(kind, scanner, group, answer).other(from.name()).message(id)
                .seenBy(scanner.name());
        send(Message.Type.REQUEST, group, scanner, from.id(), answer, sequence);
        observe(group.label(), null, null);
    }

    private void commitTransfer(VirtualScanner scanner, Message request)
            throws StoreException, ProtocolException {
        TicketGroup group = manifest.group(request.group());
        Answer answer = ask(scanner, group,
                new Command.Export(scanner.requestsRead().get(request.id())));
        Kind kind = switch (answer.outcome().kind()) {
            case DONE -> Kind.GRANT_COMMITTED;
            case REPEATED -> Kind.GRANT_SHOWN_AGAIN;
            case REFUSED, FAILED -> Kind.TRANSFER_REFUSED;
        };
        String id = idFor(answer);
        int sequence = describe(kind, scanner, group, answer)
                .other(SyntheticEvent.nameOf(request.from())).message(id)
                .causedBy(request.createdBy()).seenBy(scanner.name());
        send(Message.Type.GRANT, group, scanner, request.from(), answer, sequence);
        if (kind == Kind.GRANT_COMMITTED) {
            GrantChain chain =
                    GrantChain.decode(answer.decision().message().orElseThrow().toByteArray());
            List<String> holders = new ArrayList<>();
            holders.add(SyntheticEvent.nameOf(group.owner()));
            for (SignedGrant hop : chain.hops()) {
                holders.add(SyntheticEvent.nameOf(hop.grant().destination()));
            }
            paths.put(group.label(), List.copyOf(holders));
        }
        observe(group.label(), null, null);
    }

    private void deliver(Message message, VirtualScanner reader) throws StoreException {
        boolean fromCopy = !isShown(message);
        int presented = present(message, reader.id(), Result.READ, fromCopy);
        int read = trace.add(step, Kind.MESSAGE_READ).scanner(reader.name())
                .other(SyntheticEvent.nameOf(message.from())).message(message.id())
                .group(manifest.group(message.group()).label()).causedBy(presented)
                .seenByObserverOnly();
        String repeatReader = transport.wasAccepted(message, reader) ? reader.name() : null;
        if (read(message, reader, read)) {
            transport.accepted(message, reader);
        }
        observe(manifest.group(message.group()).label(), null, repeatReader);
    }

    /** Whether the reader has acted on the message, now or earlier. */
    private boolean read(Message message, VirtualScanner reader, int cause)
            throws StoreException {
        TicketGroup group = manifest.group(message.group());
        String sender = SyntheticEvent.nameOf(message.from());
        if (message.type() == Message.Type.REQUEST) {
            // The engine sees a request only when the volunteer agrees to it.
            reader.requestsRead().put(message.id(), message.bytes());
            refresh(reader);
            trace.add(step, Kind.REQUEST_READ).scanner(reader.name()).group(group.label())
                    .other(sender).message(message.id()).causedBy(cause).seenBy(reader.name());
            return true;
        }
        boolean grant = message.type() == Message.Type.GRANT;
        Answer answer = ask(reader, group, grant
                ? new Command.Import(message.bytes()) : new Command.Acknowledge(message.bytes()));
        Kind kind = switch (answer.outcome().kind()) {
            case DONE -> grant ? Kind.GRANT_IMPORTED : Kind.RECEIPT_RECEIVED;
            case REPEATED -> grant ? Kind.GRANT_REPEATED : Kind.RECEIPT_REPEATED;
            case REFUSED, FAILED -> grant ? Kind.GRANT_REFUSED : Kind.RECEIPT_REFUSED;
        };
        int sequence = describe(kind, reader, group, answer).other(sender).message(message.id())
                .causedBy(cause).seenBy(reader.name());
        if (kind == Kind.GRANT_IMPORTED) {
            String id = idFor(answer);
            int created = trace.add(step, Kind.RECEIPT_CREATED).scanner(reader.name())
                    .group(group.label()).other(sender).message(id).causedBy(sequence)
                    .journaled(answer.journaled()).seenBy(reader.name());
            send(Message.Type.RECEIPT, group, reader, message.from(), answer, created);
        }
        return answer.outcome().kind() == Outcome.Kind.DONE
                || answer.outcome().kind() == Outcome.Kind.REPEATED;
    }

    private void drop(Message message) {
        int presented = present(message, message.to(), Result.DROPPED, !isShown(message));
        trace.add(step, Kind.MESSAGE_DROPPED).message(message.id())
                .scanner(SyntheticEvent.nameOf(message.from()))
                .other(SyntheticEvent.nameOf(message.to()))
                .group(manifest.group(message.group()).label()).causedBy(presented)
                .reason(message.type().name()).seenByObserverOnly();
        observe(manifest.group(message.group()).label(), null, null);
    }

    /** The sender knows that it has shown its code. Whether anybody read it, it cannot know. */
    private int present(Message message, int shownTo, Result result, boolean fromCopy) {
        transport.attempted(message.id(), new Attempt(step, shownTo, result, fromCopy));
        String sender = SyntheticEvent.nameOf(message.from());
        Trace.Entry entry = trace.add(step, Kind.MESSAGE_PRESENTED).scanner(sender)
                .other(SyntheticEvent.nameOf(shownTo)).message(message.id())
                .group(manifest.group(message.group()).label()).causedBy(message.createdBy());
        return fromCopy
                ? entry.reason("EARLIER_COPY").seenByObserverOnly()
                : entry.reason(message.type().name()).seenBy(sender);
    }

    private void delay(Message message, int actions) {
        transport.delay(message.id(), step + actions);
        trace.add(step, Kind.MESSAGE_DELAYED).message(message.id())
                .scanner(SyntheticEvent.nameOf(message.from()))
                .other(SyntheticEvent.nameOf(message.to()))
                .group(manifest.group(message.group()).label()).causedBy(message.createdBy())
                .seenByObserverOnly();
        observe(null, null, null);
    }

    private void showDueMessages() throws StoreException {
        for (Message message : transport.dueAt(step)) {
            Optional<Obstacle> obstacle = obstacle(new Action.Deliver(message.id(), null));
            if (obstacle.isEmpty()) {
                deliver(message, scanners.get(message.to()));
                continue;
            }
            transport.attempted(message.id(),
                    new Attempt(step, message.to(), Result.NOT_SHOWN, false));
            trace.add(step, Kind.MESSAGE_NOT_SHOWN).message(message.id())
                    .scanner(SyntheticEvent.nameOf(message.from()))
                    .other(SyntheticEvent.nameOf(message.to()))
                    .group(manifest.group(message.group()).label())
                    .causedBy(message.createdBy()).reason(obstacle.get().name())
                    .seenByObserverOnly();
            observe(null, null, null);
        }
    }

    private void connect(VirtualScanner scanner, boolean connected) throws StoreException {
        scanner.setConnected(connected);
        refresh(scanner);
        trace.add(step, connected ? Kind.CONNECTION_RESTORED : Kind.CONNECTION_LOST)
                .scanner(scanner.name()).seenBy(scanner.name(), TraceEvent.SERVER);
        observe(null, null, null);
    }

    private void restart(VirtualScanner scanner) throws StoreException {
        scanner.stop();
        start(scanner, Kind.SCANNER_RESTARTED);
    }

    private void start(VirtualScanner scanner, Kind kind) throws StoreException {
        startedAfter.put(scanner.id(), trace.size());
        try {
            scanner.start();
        } catch (RecoveryException e) {
            diagnostics.failed(runId, scanner.name(), e.problem().name(), e);
            putAway(scanner);
            trace.add(step, Kind.SCANNER_REFUSED_TO_START).scanner(scanner.name())
                    .reason(e.problem().name()).seenByObserverOnly();
            observe(null, null, null);
            return;
        }
        refresh(scanner);
        trace.add(step, kind).scanner(scanner.name()).seenBy(scanner.name());
        observe(null, null, null);
    }

    private void powerOff(VirtualScanner scanner) throws StoreException {
        scanner.stop();
        putAway(scanner);
        trace.add(step, Kind.SCANNER_UNAVAILABLE).scanner(scanner.name()).seenByObserverOnly();
        observe(null, null, null);
    }

    private void lose(VirtualScanner scanner) throws StoreException, IOException {
        scanner.lose();
        putAway(scanner);
        trace.add(step, Kind.SCANNER_LOST).scanner(scanner.name()).seenByObserverOnly();
        observe(null, null, null);
    }

    private void closeEvent(VirtualScanner scanner) throws StoreException {
        Answer answer = ask(scanner, null, new Command.Close());
        boolean closed = answer.outcome().kind() == Outcome.Kind.DONE
                || answer.outcome().kind() == Outcome.Kind.REPEATED;
        trace.add(step, closed ? Kind.SCANNER_CLOSED : Kind.CLOSE_REFUSED)
                .scanner(scanner.name()).outcome(answer.outcome()).journaled(answer.journaled())
                .seenBy(scanner.name());
        observe(null, null, null);
    }

    private void upload(VirtualScanner scanner) throws StoreException {
        EvidenceInbox.DeviceEvidence known = inbox.from(scanner.id());
        List<JournalEntry> more = scanner.journalAfter(known.entries().size());
        Optional<Bytes> head = known.finalHead().isPresent()
                ? Optional.empty() : scanner.snapshot().finalHead();
        Trace.Entry entry;
        try {
            inbox = inbox.with(scanner.id(), more, head);
            entry = trace.add(step, Kind.EVIDENCE_UPLOADED).reason(more.size()
                    + (head.isPresent() ? " entries and the final head" : " entries"));
        } catch (EvidenceInbox.RejectedException e) {
            diagnostics.failed(runId, scanner.name(), Kind.EVIDENCE_REJECTED.name(), e);
            entry = trace.add(step, Kind.EVIDENCE_REJECTED);
        }
        entry.scanner(scanner.name()).seenBy(scanner.name(), TraceEvent.SERVER);
        observe(null, null, null);
    }

    /** What an engine answered, and what its own records said before and after. */
    private record Answer(Decision decision, String before, String after, Long journaled) {
        Outcome outcome() {
            return decision.outcome();
        }
    }

    private Answer ask(VirtualScanner scanner, TicketGroup group, Command command)
            throws StoreException {
        String before = status(scanner.id(), group);
        int length = journals.get(scanner.id()).size();
        Decision decision = scanner.execute(command);
        refresh(scanner);
        int now = journals.get(scanner.id()).size();
        return new Answer(decision, before, status(scanner.id(), group),
                now > length ? (long) now : null);
    }

    private Trace.Entry describe(
            Kind kind, VirtualScanner scanner, TicketGroup group, Answer answer) {
        return trace.add(step, kind).scanner(scanner.name()).group(group.label())
                .outcome(answer.outcome())
                .reason(answer.decision().detail().map(Enum::name).orElse(null))
                .change(answer.before(), answer.after()).journaled(answer.journaled());
    }

    /** The ID of the message in an answer, or null if there is none. */
    private String idFor(Answer answer) {
        return answer.decision().message().map(transport::idOf).orElse(null);
    }

    private void send(
            Message.Type type, TicketGroup group, VirtualScanner from, int to, Answer answer,
            int cause) {
        answer.decision().message().ifPresent(bytes ->
                transport.add(type, group.index(), from.id(), to, bytes, step, cause));
    }

    /** Whether the sender can put this message on its screen now, from its own records. */
    private boolean isShown(Message message) {
        VirtualScanner sender = scanners.get(message.from());
        if (!sender.isRunning()) {
            return false;
        }
        return observed.get(sender.id()).snapshot().groups().stream()
                .flatMap(view -> view.messages().stream())
                .anyMatch(shown -> shown.envelope().equals(message.bytes()));
    }

    /** Somebody who has read a code may have kept a picture of it. Nobody else has one. */
    private Optional<Obstacle> cannotShow(Message message) {
        return when(!isShown(message) && !message.wasRead(), Obstacle.SENDER_CANNOT_SHOW);
    }

    private void refresh(VirtualScanner scanner) throws StoreException {
        LocalSnapshot now = scanner.snapshot();
        Observed last = observed.get(scanner.id());
        if (last != null && last.snapshot().equals(now)) {
            now = last.snapshot();
        }
        List<JournalEntry> journal = journals.get(scanner.id());
        journal.addAll(scanner.journalAfter(journal.size()));
        observed.put(scanner.id(), new Observed(scanner.power(), scanner.isConnected(), now,
                startedAfter.get(scanner.id()), List.copyOf(scanner.requestsRead().keySet())));
    }

    /** Keeps the last thing that was seen of a scanner that can no longer be looked at. */
    private void putAway(VirtualScanner scanner) {
        Observed last = observed.get(scanner.id());
        observed.put(scanner.id(), new Observed(scanner.power(), last.connected(),
                last.snapshot(), last.startedAfter(), List.of()));
    }

    private void observe(String group, Entry entry, String repeatReader) {
        Map<String, ScannerState> states = new TreeMap<>();
        for (VirtualScanner scanner : scanners.values()) {
            if (scanner.isRunning()) {
                try {
                    refresh(scanner);
                } catch (StoreException e) {
                    throw new BrokenException(e);
                }
            }
            states.put(scanner.name(), stateOf(scanner));
        }
        report = monitor.observe(
                new Observation(step, group, entry, repeatReader, states, paths));
    }

    private ScannerState stateOf(VirtualScanner scanner) {
        Map<String, GroupState> groups = new HashMap<>();
        for (GroupView view : observed.get(scanner.id()).snapshot().groups()) {
            Set<Long> used = Set.copyOf(usedTickets(view));
            groups.put(view.group().label(), new GroupState(view.status() == Status.ACTIVE,
                    view.status() == Status.SENT_UNCONFIRMED
                            || view.status() == Status.SENT_CONFIRMED, used));
        }
        Set<Long> recorded = new HashSet<>();
        for (JournalEntry entry : journals.get(scanner.id())) {
            if (entry.kind() == JournalEntry.Kind.ADMITTED) {
                recorded.add(EvidenceInbox.ticketIn(entry));
            }
        }
        return new ScannerState(scanner.isRunning(), groups, recorded);
    }

    static List<Long> usedTickets(GroupView view) {
        List<Long> tickets = new ArrayList<>();
        view.used().ifPresent(used -> {
            for (int position = 0; position < view.group().size(); position++) {
                if (used.isUsed(position)) {
                    tickets.add(view.group().firstTicket() + position);
                }
            }
        });
        return tickets;
    }

    private String status(int scanner, TicketGroup group) {
        return group == null ? null : statusIn(observed.get(scanner), group);
    }

    static String statusIn(Observed scanner, TicketGroup group) {
        return scanner.snapshot().group(group.index())
                .map(view -> view.status().name()).orElse(NOT_HELD);
    }

    private void record(Action action) {
        history.add(new StepRecord(step, action, trace.size(), observed,
                transport.all(), forged, paths, inbox, report));
    }

    int step() {
        return step;
    }

    StepRecord at(int wanted) {
        return history.get(wanted);
    }

    StepRecord latest() {
        return history.get(history.size() - 1);
    }

    List<StepRecord> history() {
        return List.copyOf(history);
    }

    Trace trace() {
        return trace;
    }

    EventManifest manifest() {
        return manifest;
    }

    /** The first entries of a scanner's journal, as it was at some step. */
    List<JournalEntry> journal(int scanner, long length) {
        return List.copyOf(journals.get(scanner).subList(0, (int) length));
    }

    private VirtualScanner reader(Action.Deliver deliver) {
        return deliver.to() == null
                ? scanners.get(message(deliver.message()).to()) : scanner(deliver.to());
    }

    private VirtualScanner scanner(String name) {
        for (VirtualScanner scanner : scanners.values()) {
            if (scanner.name().equals(name)) {
                return scanner;
            }
        }
        throw invalid("there is no such scanner");
    }

    private TicketGroup group(String label) {
        for (TicketGroup group : manifest.groups()) {
            if (group.label().equals(label)) {
                return group;
            }
        }
        throw invalid("there is no such group");
    }

    private Message message(String id) {
        Message message = id == null ? null : transport.get(id);
        if (message == null) {
            throw invalid("there is no such message");
        }
        return message;
    }

    private static Optional<Obstacle> notRunning(VirtualScanner scanner) {
        return switch (scanner.power()) {
            case RUNNING -> Optional.empty();
            case OFF -> Optional.of(Obstacle.SCANNER_OFF);
            case LOST -> Optional.of(Obstacle.SCANNER_LOST);
        };
    }

    private static Optional<Obstacle> when(boolean condition, Obstacle obstacle) {
        return condition ? Optional.of(obstacle) : Optional.empty();
    }

    private static SimulatorException invalid(String message) {
        return new SimulatorException(Code.INVALID_REQUEST, message);
    }

    /** Closes every database and deletes every file. Does as much as it can if something fails. */
    @Override
    public void close() {
        for (VirtualScanner scanner : scanners.values()) {
            try {
                scanner.close();
            } catch (StoreException e) {
                diagnostics.failed(runId, scanner.name(), "CLOSE", e);
            }
        }
        try (Stream<Path> files = Files.walk(directory)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(file);
            }
        } catch (IOException e) {
            diagnostics.failed(runId, null, "DELETE", e);
        }
    }
}
