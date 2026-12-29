package splittheline.simulator;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import splittheline.core.Bytes;
import splittheline.core.Device;
import splittheline.core.Grant;
import splittheline.core.GrantChain;
import splittheline.core.JournalEntry;
import splittheline.core.ProtocolException;
import splittheline.core.Receipt;
import splittheline.core.SignedGrant;
import splittheline.core.TicketGroup;
import splittheline.core.TransferRequest;
import splittheline.core.scanner.LocalSnapshot.GroupView;
import splittheline.core.scanner.LocalSnapshot.Status;
import splittheline.core.scanner.Phase;
import splittheline.simulator.StepRecord.Observed;
import splittheline.simulator.TraceEvent.Kind;
import splittheline.simulator.view.EventView;
import splittheline.simulator.view.GroupAuthority;
import splittheline.simulator.view.LocalEntry;
import splittheline.simulator.view.LocalTraceView;
import splittheline.simulator.view.ObserverView;
import splittheline.simulator.view.ScannerView;
import splittheline.simulator.view.ServerView;
import splittheline.simulator.view.TraceEntry;

/**
 * What each perspective has at one recorded step. A scanner's view is built from its own snapshot and
 * journal, and the server's from its inbox. Neither is a reduced copy of the observer's view, so
 * there is nothing in them that would have to be hidden.
 */
final class Projection {
    static final String OBSERVER = "OBSERVER";
    /** Everything is newer than this. */
    static final int BEFORE_ALL = -1;

    private final Simulation simulation;
    private final StepRecord record;

    Projection(Simulation simulation, StepRecord record) {
        this.simulation = simulation;
        this.record = record;
    }

    ObserverView observer(ObserverView.Guide guide) {
        List<TraceEvent> events = simulation.trace().upTo(record.lastEvent());
        List<ObserverView.Group> groups = groups();
        return new ObserverView(OBSERVER, record.step(), simulation.latest().step(), event(),
                scanners(), groups, messages(), totals(events), rejections(events), server(),
                monitor(), assessment(groups), guide);
    }

    private List<ObserverView.Scanner> scanners() {
        List<ObserverView.Scanner> scanners = new ArrayList<>();
        for (Device device : simulation.manifest().devices()) {
            Observed scanner = record.scanners().get(device.id());
            scanners.add(new ObserverView.Scanner(SyntheticEvent.nameOf(device.id()),
                    device.role().name(), SyntheticEvent.simulatedBatteryOf(device.id()),
                    scanner.power().name(), scanner.connected(),
                    scanner.snapshot().phase().name(), authority(scanner),
                    scanner.requestsRead(), scanner.snapshot().journalLength(),
                    scanner.snapshot().lastAdmission().orElse(null)));
        }
        return scanners;
    }

    private List<ObserverView.Group> groups() {
        Map<Long, List<Long>> admitted = new HashMap<>();
        for (int device : record.scanners().keySet()) {
            for (JournalEntry entry : journalOf(device)) {
                if (entry.kind() == JournalEntry.Kind.ADMITTED) {
                    long ticket = EvidenceInbox.ticketIn(entry);
                    admitted.computeIfAbsent(simulation.manifest().groupOfTicket(ticket).index(),
                            index -> new ArrayList<>()).add(ticket);
                }
            }
        }
        List<ObserverView.Group> groups = new ArrayList<>();
        for (TicketGroup group : simulation.manifest().groups()) {
            Integer holder = holderOf(group);
            String state = "IN_TRANSIT";
            if (holder != null) {
                Observed scanner = record.scanners().get(holder);
                state = scanner.power() != VirtualScanner.Power.RUNNING ? "HOLDER_UNAVAILABLE"
                        : scanner.snapshot().phase() == Phase.CLOSED ? "CLOSED" : "HELD";
            }
            List<String> path = record.paths().getOrDefault(
                    group.label(), List.of(SyntheticEvent.nameOf(group.owner())));
            Availability availability = Availability.of(record, group, holder);
            groups.add(new ObserverView.Group(group.label(), group.firstTicket(),
                    group.lastTicket(), state,
                    holder == null ? null : SyntheticEvent.nameOf(holder),
                    availability.state().name(),
                    availability.cause() == null ? null : availability.cause().name(),
                    admitted.getOrDefault(group.index(), List.of()).stream().sorted().toList(),
                    path, simulation.manifest().maxTransfers() - (path.size() - 1)));
        }
        return groups;
    }

    /** The scanner whose own records say that it holds the group, or null. */
    Integer holderOf(TicketGroup group) {
        for (int device : new TreeMap<>(record.scanners()).keySet()) {
            if (Simulation.statusIn(record.scanners().get(device), group)
                    .equals(Status.ACTIVE.name())) {
                return device;
            }
        }
        return null;
    }

    private List<ObserverView.Message> messages() {
        return record.messages().stream().map(message -> new ObserverView.Message(
                message.id(), message.type().name(),
                simulation.manifest().group(message.group()).label(),
                SyntheticEvent.nameOf(message.from()), SyntheticEvent.nameOf(message.to()),
                message.state().name(), message.bytes().size(), message.createdAt(),
                message.createdBy(), message.dueAt(),
                message.attempts().stream().map(attempt -> new ObserverView.Attempt(
                        attempt.step(), SyntheticEvent.nameOf(attempt.shownTo()),
                        attempt.result().name(), attempt.fromCopy())).toList())).toList();
    }

    private static ObserverView.Totals totals(List<TraceEvent> events) {
        Set<Long> tickets = new HashSet<>();
        int admissions = 0;
        int rejected = 0;
        int failed = 0;
        int transfers = 0;
        for (TraceEvent event : events) {
            switch (event.kind()) {
                case SCAN_ADMITTED -> {
                    admissions++;
                    tickets.add(event.ticket());
                }
                case SCAN_REJECTED -> rejected++;
                case SCAN_FAILED -> failed++;
                case GRANT_IMPORTED -> transfers++;
                default -> { }
            }
        }
        return new ObserverView.Totals(
                tickets.size(), admissions - tickets.size(), rejected, failed, transfers);
    }

    private static List<ObserverView.Rejection> rejections(List<TraceEvent> events) {
        List<ObserverView.Rejection> rejections = new ArrayList<>();
        Set<Long> used = new HashSet<>();
        String forgery = null;
        for (TraceEvent event : events) {
            if (event.kind() == Kind.SCAN_ADMITTED) {
                used.add(event.ticket());
            } else if (event.kind() == Kind.SCAN_REJECTED) {
                rejections.add(new ObserverView.Rejection(event.sequence(), event.step(),
                        event.scanner(), event.ticket(), event.group(), event.outcome(),
                        event.reason(), forgery,
                        forgery == null ? used.contains(event.ticket()) : null));
            }
            forgery = event.kind() == Kind.FORGERY_SHOWN ? event.reason() : null;
        }
        return rejections;
    }

    private ObserverView.Monitor monitor() {
        return new ObserverView.Monitor(record.report().status().name(),
                record.report().findings().stream().map(finding -> new ObserverView.Check(
                        finding.rule().name(), finding.status().name(), finding.detail(),
                        finding.step())).toList());
    }

    private ObserverView.Assessment assessment(List<ObserverView.Group> groups) {
        List<String> broken = record.report().findings().stream()
                .filter(finding -> finding.status() == CorrectnessMonitor.Status.VIOLATED)
                .map(finding -> finding.rule().name()).toList();
        List<ObserverView.Unseen> unseen = new ArrayList<>();
        for (Device device : simulation.manifest().devices()) {
            VirtualScanner.Power power = record.scanners().get(device.id()).power();
            if (power != VirtualScanner.Power.RUNNING) {
                String name = SyntheticEvent.nameOf(device.id());
                unseen.add(new ObserverView.Unseen(name, power == VirtualScanner.Power.LOST,
                        groups.stream().filter(group -> name.equals(group.holder()))
                                .map(ObserverView.Group::label).toList()));
            }
        }
        return new ObserverView.Assessment(broken.isEmpty() ? "NO_VIOLATION_SEEN" : "VIOLATED",
                broken, in(groups, Availability.State.STOPPED),
                in(groups, Availability.State.PAUSED),
                unseen.isEmpty() ? "COMPLETE" : "INCOMPLETE", unseen);
    }

    private static List<String> in(List<ObserverView.Group> groups, Availability.State state) {
        return groups.stream().filter(group -> group.availability().equals(state.name()))
                .map(ObserverView.Group::label).toList();
    }

    ScannerView scanner(int id) {
        return scanner(id, BEFORE_ALL);
    }

    /** @param since a step. The view says how much of it is newer. */
    ScannerView scanner(int id, int since) {
        Observed scanner = record.scanners().get(id);
        boolean available = scanner.power() == VirtualScanner.Power.RUNNING;
        List<JournalEntry> journal = journalOf(id);
        List<ScannerView.Offer> offers = new ArrayList<>();
        if (available) {
            for (GroupView view : scanner.snapshot().groups()) {
                view.messages().forEach(message -> offers.add(new ScannerView.Offer(
                        message.type().name(), view.group().label(),
                        SyntheticEvent.nameOf(message.to()))));
            }
        }
        Predicate<TraceEvent> remembered = event ->
                available && event.sequence() > scanner.startedAfter();
        return new ScannerView(SyntheticEvent.nameOf(id), SyntheticEvent.nameOf(id), roleOf(id),
                SyntheticEvent.simulatedBatteryOf(id),
                available, scanner.connected(),
                scanner.snapshot().phase().name(), event(), authority(scanner),
                scanner.snapshot().lastAdmission().orElse(null), others(id, journal), offers,
                scanner.requestsRead().size(),
                local(SyntheticEvent.nameOf(id), remembered),
                recent(SyntheticEvent.nameOf(id), remembered, since),
                journal.stream().map(this::line).toList());
    }

    /** What this scanner holds in writing about the others, taken from its own journal. */
    private List<ScannerView.Other> others(int id, List<JournalEntry> journal) {
        Map<Integer, List<ScannerView.Fact>> known = new HashMap<>();
        for (JournalEntry entry : journal) {
            if (entry.kind() == JournalEntry.Kind.IMPORTED) {
                for (SignedGrant hop : chainIn(entry).hops()) {
                    Grant grant = hop.grant();
                    known.computeIfAbsent(grant.source(), device -> new ArrayList<>())
                            .add(new ScannerView.Fact("GAVE_GROUP_UP", labelOf(grant.group()),
                                    "GRANT", entry.sequence()));
                }
            } else if (entry.kind() == JournalEntry.Kind.ACKNOWLEDGED) {
                Receipt receipt = receiptIn(entry);
                known.computeIfAbsent(receipt.recipient(), device -> new ArrayList<>())
                        .add(new ScannerView.Fact("RECEIVED_GROUP", labelOf(receipt.group()),
                                "RECEIPT", entry.sequence()));
            }
        }
        return simulation.manifest().devices().stream().filter(device -> device.id() != id)
                .map(device -> new ScannerView.Other(SyntheticEvent.nameOf(device.id()),
                        device.role().name(),
                        List.copyOf(known.getOrDefault(device.id(), List.of()))))
                .toList();
    }

    private ScannerView.JournalLine line(JournalEntry entry) {
        String group = null;
        Long ticket = null;
        switch (entry.kind()) {
            case ADMITTED -> {
                ticket = EvidenceInbox.ticketIn(entry);
                group = simulation.manifest().groupOfTicket(ticket).label();
            }
            case EXPORTED, IMPORTED, CONFLICT -> group = labelOf(chainIn(entry).last().group());
            case ACKNOWLEDGED -> group = labelOf(receiptIn(entry).group());
            case REQUESTED -> group = labelOf(requestedGroup(entry));
            case ENROLLED, OPENED, CLOSED -> { }
        }
        return new ScannerView.JournalLine(entry.sequence(), entry.kind().name(), group, ticket,
                entry.digest().toString());
    }

    ServerView server() {
        return server(BEFORE_ALL);
    }

    /** @param since a step. The view says how much of it is newer. */
    ServerView server(int since) {
        List<ServerView.Evidence> evidence = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        Map<Long, List<String>> admissions = new TreeMap<>();
        Map<Bytes, ServerView.Transfer> transfers = new HashMap<>();
        List<Bytes> order = new ArrayList<>();
        for (Device device : simulation.manifest().devices()) {
            String name = SyntheticEvent.nameOf(device.id());
            EvidenceInbox.DeviceEvidence received = record.inbox().from(device.id());
            Observed scanner = record.scanners().get(device.id());
            boolean complete = received.finalHead().isPresent();
            if (!complete) {
                missing.add(name);
            }
            evidence.add(new ServerView.Evidence(name,
                    complete ? "FINAL" : received.entries().isEmpty() ? "NONE" : "PARTIAL",
                    received.entries().size(), scanner.connected()
                            && scanner.power() == VirtualScanner.Power.RUNNING));
            for (JournalEntry entry : received.entries()) {
                if (entry.kind() == JournalEntry.Kind.ADMITTED) {
                    admissions.computeIfAbsent(
                            EvidenceInbox.ticketIn(entry), ticket -> new ArrayList<>()).add(name);
                } else if (entry.kind() == JournalEntry.Kind.EXPORTED
                        || entry.kind() == JournalEntry.Kind.IMPORTED) {
                    Bytes grant = entry.operationId();
                    if (!transfers.containsKey(grant)) {
                        order.add(grant);
                    }
                    transfers.merge(grant, transfer(entry, name), Projection::alsoReported);
                }
            }
        }
        List<ServerView.Admission> list = new ArrayList<>();
        admissions.forEach((ticket, scanners) -> scanners.forEach(name -> list.add(
                new ServerView.Admission(ticket,
                        simulation.manifest().groupOfTicket(ticket).label(), name))));
        return new ServerView(TraceEvent.SERVER, event(), evidence,
                new ServerView.Coverage(missing.isEmpty(), missing), list,
                order.stream().map(transfers::get).toList(),
                admissions.entrySet().stream().filter(entry -> entry.getValue().size() > 1)
                        .map(Map.Entry::getKey).toList(),
                record.inbox().status().name(), events(TraceEvent.SERVER, event -> true, false),
                recent(TraceEvent.SERVER, event -> true, since));
    }

    private ServerView.Transfer transfer(JournalEntry entry, String reporter) {
        Grant grant = chainIn(entry).last();
        return new ServerView.Transfer(labelOf(grant.group()),
                SyntheticEvent.nameOf(grant.source()),
                SyntheticEvent.nameOf(grant.destination()), List.of(reporter));
    }

    private static ServerView.Transfer alsoReported(
            ServerView.Transfer first, ServerView.Transfer second) {
        List<String> reporters = new ArrayList<>(first.reportedBy());
        reporters.addAll(second.reportedBy());
        return new ServerView.Transfer(first.group(), first.from(), first.to(), reporters);
    }

    List<TraceEntry> observerEvents(int after) {
        return simulation.trace().upTo(record.lastEvent()).stream()
                .filter(event -> event.sequence() > after)
                .map(event -> new TraceEntry(event.sequence(), event.step(), event.kind().name(),
                        event.scanner(), event.group(), event.ticket(), event.message(),
                        event.other(), event.outcome(), event.reason(), event.causedBy(),
                        event.before(), event.after(), event.journalSequence())).toList();
    }

    /** What a scanner still has: everything it wrote down, and the rest since it was started. */
    LocalTraceView scannerTrace(int id, int since) {
        Observed scanner = record.scanners().get(id);
        boolean running = scanner.power() == VirtualScanner.Power.RUNNING;
        Predicate<TraceEvent> remembered = event -> event.journalSequence() != null
                || running && event.sequence() > scanner.startedAfter();
        String name = SyntheticEvent.nameOf(id);
        return new LocalTraceView(name, recent(name, remembered, since), local(name, remembered));
    }

    LocalTraceView serverTrace(int since) {
        ServerView view = server(since);
        return new LocalTraceView(TraceEvent.SERVER, view.recent(), view.events());
    }

    private List<LocalEntry> local(String viewer, Predicate<TraceEvent> remembered) {
        return events(viewer, remembered, true);
    }

    private List<TraceEvent> noticed(String viewer, Predicate<TraceEvent> remembered) {
        return simulation.trace().upTo(record.lastEvent()).stream()
                .filter(event -> event.isSeenBy(viewer) && remembered.test(event)).toList();
    }

    private int recent(String viewer, Predicate<TraceEvent> remembered, int since) {
        return (int) noticed(viewer, remembered).stream()
                .filter(event -> event.step() > since).count();
    }

    /** Numbers the events from 1, because gaps would show that something else had happened. */
    private List<LocalEntry> events(
            String viewer, Predicate<TraceEvent> remembered, boolean ownRecords) {
        Map<Integer, Integer> numbers = new HashMap<>();
        List<LocalEntry> entries = new ArrayList<>();
        for (TraceEvent event : noticed(viewer, remembered)) {
            int number = entries.size() + 1;
            numbers.put(event.sequence(), number);
            entries.add(new LocalEntry(number, event.kind().name(), event.scanner(), event.group(),
                    event.ticket(), event.other(), event.outcome(), event.reason(),
                    event.causedBy() == null ? null : numbers.get(event.causedBy()),
                    ownRecords ? event.before() : null, ownRecords ? event.after() : null,
                    ownRecords ? event.journalSequence() : null));
        }
        return entries;
    }

    private EventView event() {
        return new EventView(SyntheticEvent.NAME, simulation.manifest().ticketCount(),
                simulation.manifest().maxTransfers(),
                simulation.manifest().groups().stream().map(group -> new EventView.Group(
                        group.label(), group.firstTicket(), group.lastTicket(),
                        SyntheticEvent.nameOf(group.owner()))).toList(),
                simulation.manifest().devices().stream().map(device -> new EventView.Scanner(
                        SyntheticEvent.nameOf(device.id()), device.role().name())).toList());
    }

    private static List<GroupAuthority> authority(Observed scanner) {
        return scanner.snapshot().groups().stream().map(view -> new GroupAuthority(
                view.group().label(), view.group().firstTicket(), view.group().lastTicket(),
                view.status().name(),
                view.used().isPresent() ? Simulation.usedTickets(view) : null,
                unknown(view.status()))).toList();
    }

    private static List<String> unknown(Status status) {
        return switch (status) {
            case ACTIVE -> List.of();
            case REQUESTED -> List.of("GRANT_ISSUED", "CURRENT_HOLDER", "LATER_ADMISSIONS");
            case SENT_UNCONFIRMED ->
                    List.of("GRANT_ARRIVED", "CURRENT_HOLDER", "LATER_ADMISSIONS");
            // The recipient had it. It may have passed it on since.
            case SENT_CONFIRMED -> List.of("CURRENT_HOLDER", "LATER_ADMISSIONS");
        };
    }

    private List<JournalEntry> journalOf(int device) {
        return simulation.journal(
                device, record.scanners().get(device).snapshot().journalLength());
    }

    private String roleOf(int id) {
        return simulation.manifest().isSpare(id) ? "SPARE" : "SCANNER";
    }

    private String labelOf(long group) {
        return simulation.manifest().group(group).label();
    }

    static GrantChain chainIn(JournalEntry entry) {
        try {
            return GrantChain.decode(entry.body().toByteArray());
        } catch (ProtocolException e) {
            throw new IllegalStateException("a journal entry is damaged", e);
        }
    }

    private static Receipt receiptIn(JournalEntry entry) {
        try {
            return Receipt.decode(entry.body().toByteArray());
        } catch (ProtocolException e) {
            throw new IllegalStateException("a journal entry is damaged", e);
        }
    }

    private static long requestedGroup(JournalEntry entry) {
        try {
            return TransferRequest.decode(entry.body().toByteArray()).group();
        } catch (ProtocolException e) {
            throw new IllegalStateException("a journal entry is damaged", e);
        }
    }
}
