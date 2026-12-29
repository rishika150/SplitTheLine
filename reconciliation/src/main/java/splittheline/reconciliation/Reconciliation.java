package splittheline.reconciliation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import splittheline.core.Bytes;
import splittheline.core.EventManifest;
import splittheline.core.Grant;
import splittheline.core.GrantChain;
import splittheline.core.JournalEntry;
import splittheline.core.ProtocolException;
import splittheline.core.Receipt;
import splittheline.core.SignedGrant;
import splittheline.core.TicketGroup;
import splittheline.core.TransferRequest;
import splittheline.core.UsedBitmap;
import splittheline.reconciliation.Incident.Kind;
import splittheline.reconciliation.Report.LaneState;

/**
 * Compares the journals of an event with each other and with the rules.
 *
 * <p>An event is only {@link Report.Status#RECONCILED} if every phone has handed in an unbroken journal
 * up to an end that it has signed, every lane has ended at a phone that closed with it, and nothing
 * contradicts anything else. Everything short of that is named as an {@link Incident}.
 */
public final class Reconciliation {
    /** Where one signed handover shows up. */
    private static final class Handover {
        final Grant grant;
        /** Entries in which its source says that it has given the lane away. */
        final List<EvidenceRef> released = new ArrayList<>();
        /** Entries in which its recipient says that it has the lane. */
        final List<EvidenceRef> imported = new ArrayList<>();
        /** Entries that contain the recipient's signature under it. */
        final List<EvidenceRef> receipts = new ArrayList<>();
        /** Every entry in which its bytes occur. */
        final List<EvidenceRef> seen = new ArrayList<>();

        Handover(Grant grant) {
            this.grant = grant;
        }

        boolean wasReceived() {
            return !imported.isEmpty() || !receipts.isEmpty();
        }
    }

    private record Admission(int device, long sequence) {}

    private final EventManifest manifest;
    private final Map<Integer, Journal> journals = new TreeMap<>();
    private final Map<Integer, Replay> replays = new TreeMap<>();
    private final Map<Bytes, Handover> handovers = new TreeMap<>(
            (one, other) -> one.toString().compareTo(other.toString()));
    private final Map<Long, List<EvidenceRef>> admissions = new TreeMap<>();
    /** By grant, because the grant itself may only turn up in a journal that is looked at later. */
    private final Map<Bytes, List<EvidenceRef>> receipts = new HashMap<>();
    private final List<Incident> incidents = new ArrayList<>();
    private final Set<Long> unexplained = new TreeSet<>();

    private Reconciliation(EventManifest manifest, Map<Integer, DeviceEvidence> evidence) {
        this.manifest = manifest;
        manifest.devices().forEach(device -> journals.put(device.id(), new Journal(
                device.id(), evidence.getOrDefault(device.id(), DeviceEvidence.NONE))));
    }

    /** @param evidence by phone. A phone that is not there has not handed in anything. */
    public static Report of(EventManifest manifest, Map<Integer, DeviceEvidence> evidence) {
        return new Reconciliation(manifest, evidence).report();
    }

    /** One phone's journal by itself, for telling it what is still missing. */
    public static Report.Device journal(
            EventManifest manifest, int device, DeviceEvidence evidence) {
        return of(manifest, Map.of(device, evidence)).devices().stream()
                .filter(one -> one.id() == device).findFirst().orElseThrow();
    }

    private Report report() {
        journals.values().forEach(this::examineJournal);
        journals.values().forEach(this::collectClaims);
        examineAdmissions();
        List<Report.Lane> lanes = manifest.groups().stream().map(this::examineLane).toList();
        examineRequests(lanes);
        incidents.sort(Incident.ORDER);

        List<Report.Device> devices = journals.values().stream().map(this::describe).toList();
        int all = admissions.values().stream().mapToInt(List::size).sum();
        return new Report(status(devices, lanes), devices, lanes,
                new Report.Totals(manifest.ticketCount(), admissions.size(), all - admissions.size(),
                        unexplained.size()),
                incidents);
    }

    private Report.Status status(List<Report.Device> devices, List<Report.Lane> lanes) {
        if (incidents.stream().anyMatch(
                incident -> incident.kind().weight() == Incident.Weight.CONTRADICTION)) {
            return Report.Status.CONTRADICTORY;
        }
        // Said in full, and not only as the absence of incidents.
        boolean clean = incidents.isEmpty()
                && devices.stream().allMatch(
                        device -> device.journal() == Report.Journal.COMPLETE)
                && lanes.stream().allMatch(lane -> lane.state() == LaneState.FINISHED
                        && lane.transfers().stream().allMatch(
                                transfer -> transfer.released() && transfer.received()));
        return clean ? Report.Status.RECONCILED : Report.Status.INCOMPLETE;
    }

    // One phone at a time

    private void examineJournal(Journal journal) {
        int device = journal.device;
        if (!journal.forks.isEmpty()) {
            add(Kind.FORKED_JOURNAL, device, null, null,
                    List.of(journal.forks.keySet().iterator().next()),
                    refs(device, journal.forks.values().stream().flatMap(List::stream).toList()));
        }
        if (!journal.conflictingEnds.isEmpty()) {
            add(Kind.CONFLICTING_END, device, null, null, List.copyOf(journal.conflictingEnds),
                    refs(device, journal.entries.stream()
                            .filter(entry -> journal.conflictingEnds.contains(entry.sequence()))
                            .toList()));
        }
        Replay replay = Replay.of(journal, manifest);
        replays.put(device, replay);

        if (journal.state() == Report.Journal.NONE) {
            add(Kind.NO_JOURNAL, device, null, null, List.of(), List.of());
            return;
        }
        if (!journal.missing.isEmpty()) {
            List<Long> gaps = new ArrayList<>();
            journal.missing.forEach(range -> gaps.addAll(List.of(range.first(), range.last())));
            add(Kind.MISSING_ENTRIES, device, null, null, gaps, List.of());
        }
        if (journal.signedEnd().isEmpty()) {
            add(Kind.NOT_CLOSED, device, null, null, List.of(journal.lastKnown()), List.of());
        }
    }

    /**
     * What a phone says counts as a claim even where its journal is broken or conflicting. People went in,
     * whatever else is wrong.
     */
    private void collectClaims(Journal journal) {
        Set<Admission> counted = new HashSet<>();
        Set<JournalEntry> impossible = new LinkedHashSet<>();
        replays.get(journal.device).impossible().ifPresent(impossible::add);
        for (JournalEntry entry : journal.entries) {
            EvidenceRef ref = EvidenceRef.to(journal.device, entry);
            byte[] body = entry.body().toByteArray();
            try {
                switch (entry.kind()) {
                    case ADMITTED -> {
                        long ticket = Replay.ticketIn(body);
                        // Two histories may both contain the same scan.
                        if (manifest.hasTicket(ticket)
                                && (counted.add(new Admission((int) ticket, entry.sequence())))) {
                            admissions.computeIfAbsent(ticket, number -> new ArrayList<>()).add(ref);
                        }
                    }
                    case EXPORTED, IMPORTED, CONFLICT -> collectGrants(
                            entry.kind(), GrantChain.decode(body), ref);
                    case ACKNOWLEDGED -> collectReceipt(Receipt.decode(body), ref);
                    case ENROLLED, OPENED, REQUESTED, CLOSED -> { }
                }
            } catch (ProtocolException | IllegalArgumentException e) {
                impossible.add(entry);
            }
        }
        if (!impossible.isEmpty()) {
            add(Kind.IMPOSSIBLE_ENTRY, journal.device, null, null,
                    impossible.stream().map(JournalEntry::sequence).distinct().sorted().toList(),
                    refs(journal.device, List.copyOf(impossible)));
        }
    }

    private void collectGrants(JournalEntry.Kind kind, GrantChain chain, EvidenceRef ref)
            throws ProtocolException {
        chain.verifyFor(manifest, chain.last().destination());
        for (SignedGrant hop : chain.hops()) {
            Handover handover = handover(hop.grant());
            handover.seen.add(ref);
            if (hop.grant() == chain.last()) {
                if (kind == JournalEntry.Kind.EXPORTED && ref.device() == hop.grant().source()) {
                    handover.released.add(ref);
                } else if (kind == JournalEntry.Kind.IMPORTED
                        && ref.device() == hop.grant().destination()) {
                    handover.imported.add(ref);
                }
            }
        }
    }

    private void collectReceipt(Receipt receipt, EvidenceRef ref) throws ProtocolException {
        receipt.verify(manifest);
        Bytes grant = Bytes.of(receipt.grantId());
        receipts.computeIfAbsent(grant, id -> new ArrayList<>()).add(ref);
    }

    private Handover handover(Grant grant) {
        return handovers.computeIfAbsent(Bytes.of(grant.id()), id -> new Handover(grant));
    }

    // Tickets

    private void examineAdmissions() {
        admissions.forEach((ticket, claims) -> {
            if (claims.size() > 1) {
                add(Kind.DUPLICATE_ADMISSION, null, manifest.groupOfTicket(ticket).index(), ticket,
                        List.of(), claims);
            }
        });
        handovers.forEach((id, handover) -> handover.receipts.addAll(
                receipts.getOrDefault(id, List.of())));
    }

    // One lane at a time

    private Report.Lane examineLane(TicketGroup group) {
        List<Report.Transfer> transfers = new ArrayList<>();
        Set<Integer> holders = new TreeSet<>(Set.of(group.owner()));
        int holder = group.owner();
        Bytes parent = Bytes.of(new byte[Grant.DIGEST_SIZE]);
        Handover last = null;
        boolean forked = false;
        while (true) {
            List<Handover> next = next(group.index(), holder, parent);
            if (next.isEmpty()) {
                break;
            }
            next.forEach(handover -> transfers.add(describe(handover)));
            if (next.size() > 1) {
                forked = true;
                add(Kind.CONFLICTING_GRANTS, holder, group.index(), null,
                        next.stream().map(handover -> (long) handover.grant.destination()).toList(),
                        next.stream().flatMap(handover -> handover.seen.stream()).toList());
                next.forEach(handover -> holders.add(handover.grant.destination()));
                break;
            }
            last = next.get(0);
            examineHandover(group, last, holders);
            holder = last.grant.destination();
            holders.add(holder);
            parent = Bytes.of(last.grant.id());
        }
        int admitted = 0;
        for (long ticket = group.firstTicket(); ticket <= group.lastTicket(); ticket++) {
            admitted += admissions.containsKey(ticket) ? 1 : 0;
        }
        return new Report.Lane(group.index(), state(holder, last, forked), holder, admitted,
                last == null ? OptionalInt.empty() : OptionalInt.of(used(last.grant).count()),
                transfers);
    }

    private List<Handover> next(long group, int holder, Bytes parent) {
        return handovers.values().stream()
                .filter(handover -> handover.grant.group() == group
                        && handover.grant.source() == holder
                        && Bytes.of(handover.grant.parentId()).equals(parent))
                .toList();
    }

    /**
     * A lane is finished when its last holder has closed with it. No handover can exist beyond that, so
     * nothing depends on what other phones have asked for.
     */
    private LaneState state(int holder, Handover last, boolean forked) {
        if (forked || journals.get(holder).isConflicting()
                || replays.get(holder).impossible().isPresent()) {
            return LaneState.CONFLICTING;
        }
        if (last != null && !last.wasReceived()) {
            return LaneState.IN_TRANSIT;
        }
        return journals.get(holder).isComplete() ? LaneState.FINISHED : LaneState.HOLDER_OPEN;
    }

    private void examineHandover(TicketGroup group, Handover handover, Set<Integer> holders) {
        Grant grant = handover.grant;
        UsedBitmap used = used(grant);
        Journal source = journals.get(grant.source());
        Journal recipient = journals.get(grant.destination());
        if (source.isComplete() && handover.released.isEmpty()) {
            add(Kind.HANDOVER_NOT_RECORDED, grant.source(), group.index(), null,
                    List.of((long) grant.destination()), handover.seen);
        }
        if (recipient.isComplete() && handover.imported.isEmpty() && !handover.receipts.isEmpty()) {
            add(Kind.RECEIPT_WITHOUT_IMPORT, grant.destination(), group.index(), null,
                    List.of((long) grant.source()), handover.receipts);
        }
        if (!handover.wasReceived()) {
            add(Kind.HANDOVER_NOT_RECEIVED, null, group.index(), null,
                    List.of((long) grant.source(), (long) grant.destination()), handover.seen);
        }

        // Whoever had the lane up to here can only have admitted before this handover.
        List<Long> lost = new ArrayList<>();
        List<Long> unknown = new ArrayList<>();
        List<EvidenceRef> shown = new ArrayList<>();
        for (long ticket = group.firstTicket(); ticket <= group.lastTicket(); ticket++) {
            List<EvidenceRef> before = admissions.getOrDefault(ticket, List.of()).stream()
                    .filter(claim -> holders.contains(claim.device())).toList();
            boolean isUsed = used.isUsed(group.positionOf(ticket));
            if (!isUsed && !before.isEmpty()) {
                lost.add(ticket);
                shown.addAll(before);
            } else if (isUsed && before.isEmpty()) {
                unknown.add(ticket);
            }
        }
        if (!lost.isEmpty()) {
            shown.addAll(handover.seen);
            add(Kind.USED_TICKETS_LOST, grant.source(), group.index(), null, lost, shown);
        }
        List<Long> newlyUnknown = unknown.stream().filter(unexplained::add).toList();
        if (!newlyUnknown.isEmpty()) {
            add(Kind.UNEXPLAINED_USE, grant.source(), group.index(), null, newlyUnknown,
                    handover.seen);
        }
    }

    private Report.Transfer describe(Handover handover) {
        Grant grant = handover.grant;
        return new Report.Transfer(Bytes.of(grant.id()), grant.hop(), grant.source(),
                grant.destination(), used(grant).count(), !handover.released.isEmpty(),
                handover.wasReceived(), !handover.receipts.isEmpty());
    }

    private static UsedBitmap used(Grant grant) {
        try {
            return UsedBitmap.of(grant.bitmap());
        } catch (ProtocolException e) {
            throw new IllegalStateException("a verified grant has a valid bitmap", e);
        }
    }

    // Requests that were never answered

    private void examineRequests(List<Report.Lane> lanes) {
        replays.forEach((device, replay) -> {
            Map<Long, List<TransferRequest>> byLane = new TreeMap<>();
            replay.unanswered().forEach(request -> byLane.computeIfAbsent(
                    request.group(), lane -> new ArrayList<>()).add(request));
            byLane.forEach((lane, requests) -> {
                boolean finished = lanes.get((int) (long) lane).state() == LaneState.FINISHED;
                List<Bytes> ids = requests.stream().map(TransferRequest::id).map(Bytes::of).toList();
                add(Kind.OPEN_REQUEST, device, lane, null,
                        List.of((long) requests.get(0).source(), finished ? 1L : 0L),
                        refs(device, journals.get(device).entries.stream()
                                .filter(entry -> ids.contains(entry.operationId())).toList()));
            });
        });
    }

    private Report.Device describe(Journal journal) {
        int admitted = (int) admissions.values().stream().flatMap(List::stream)
                .filter(claim -> claim.device() == journal.device).count();
        return new Report.Device(journal.device, journal.state(), journal.unbroken.size(),
                journal.missing, journal.signedEnd(), admitted,
                replays.get(journal.device).unanswered().stream()
                        .map(TransferRequest::group).distinct().sorted().toList());
    }

    private static List<EvidenceRef> refs(int device, List<JournalEntry> entries) {
        return entries.stream().map(entry -> EvidenceRef.to(device, entry)).toList();
    }

    private void add(Kind kind, Integer device, Long lane, Long ticket, List<Long> facts,
            List<EvidenceRef> evidence) {
        incidents.add(new Incident(kind,
                device == null ? OptionalInt.empty() : OptionalInt.of(device),
                lane == null ? OptionalLong.empty() : OptionalLong.of(lane),
                ticket == null ? OptionalLong.empty() : OptionalLong.of(ticket), facts, evidence));
    }
}
