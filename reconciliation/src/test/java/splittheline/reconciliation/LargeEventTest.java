package splittheline.reconciliation;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import splittheline.core.EventManifest;
import splittheline.core.EventStart;
import splittheline.core.FinalHead;
import splittheline.core.Grant;
import splittheline.core.GrantChain;
import splittheline.core.JournalEntry;
import splittheline.core.JournalEntry.Kind;
import splittheline.core.Receipt;
import splittheline.core.SignedGrant;
import splittheline.core.Ticket;
import splittheline.core.TicketGroup;
import splittheline.core.TransferRequest;
import splittheline.core.UsedBitmap;
import splittheline.core.Venue;
import splittheline.reconciliation.Report.LaneState;
import splittheline.reconciliation.Report.Status;

/**
 * 100,000 tickets in 800 lanes, 18 scanners and 2 spares. The journals are written here, together with a
 * plain account of what happened, and the report has to agree with that account.
 */
class LargeEventTest {
    private static final int TICKETS = 100_000;
    private static final int SCANNERS = 18;
    private static final int SPARES = 2;
    private static final int HANDED_OVER = 40;
    private static final int RUNS = 5;

    private final Venue venue = new Venue(UUID.randomUUID(), TICKETS, SCANNERS, SPARES, 2);
    private final EventManifest manifest = venue.manifest();
    private final Map<Integer, List<JournalEntry>> journals = new TreeMap<>();

    /** The account: who admitted each ticket, and who has each lane at the end. */
    private final Map<Long, Integer> admittedBy = new HashMap<>();
    private final Map<Long, Integer> holders = new HashMap<>();

    @Test
    void theReportAgreesWithTheAccountEveryTime() throws Exception {
        Random random = new Random(4);
        play(random);
        Map<Integer, DeviceEvidence> evidence = new HashMap<>();
        for (int device = 1; device <= SCANNERS + SPARES; device++) {
            append(device, Kind.CLOSED, manifest.digest(), new byte[0]);
            List<JournalEntry> journal = journals.get(device);
            evidence.put(device, new DeviceEvidence(journal, List.of(FinalHead.create(
                    manifest, device, journal.get(journal.size() - 1), Venue.signer(device)))));
        }

        List<Long> millis = new ArrayList<>();
        List<MemoryPoolMXBean> heap = ManagementFactory.getMemoryPoolMXBeans().stream()
                .filter(pool -> pool.getType() == MemoryType.HEAP).toList();
        long most = 0;
        for (int run = 0; run < RUNS; run++) {
            Map<Integer, DeviceEvidence> shuffled = new HashMap<>();
            evidence.forEach((device, one) -> {
                List<JournalEntry> entries = new ArrayList<>(one.entries());
                entries.addAll(one.entries().subList(0, one.entries().size() / 10));
                Collections.shuffle(entries, random);
                shuffled.put(device, new DeviceEvidence(entries, one.finalHeads()));
            });
            heap.forEach(MemoryPoolMXBean::resetPeakUsage);
            long before = System.nanoTime();
            Report report = Reconciliation.of(manifest, shuffled);
            millis.add((System.nanoTime() - before) / 1_000_000);
            most = Math.max(most, heap.stream().mapToLong(pool -> pool.getPeakUsage().getUsed()).sum());

            assertEquals(List.of(), report.incidents());
            assertEquals(Status.RECONCILED, report.status());
            assertEquals(admittedBy.size(), report.totals().admitted());
            for (Report.Lane lane : report.lanes()) {
                assertEquals(LaneState.FINISHED, lane.state());
                assertEquals(holders.get(lane.index()), lane.holder());
            }
            for (Report.Device device : report.devices()) {
                assertEquals(Collections.frequency(admittedBy.values(), device.id()),
                        device.admissions());
            }
        }
        System.out.printf("evidence: %d tickets, %d admitted, %d lanes, %d handovers, %d entries;"
                        + " milliseconds per run %s, at most %d MB of heap, with the evidence and garbage%n",
                TICKETS, admittedBy.size(), manifest.groups().size(), HANDED_OVER,
                journals.values().stream().mapToInt(List::size).sum(), millis, most >> 20);
    }

    private void play(Random random) throws Exception {
        byte[] start = EventStart.create(manifest, Venue.issuer()).encoded();
        for (int device = 1; device <= SCANNERS + SPARES; device++) {
            append(device, Kind.ENROLLED, manifest.digest(), new byte[0]);
            append(device, Kind.OPENED, manifest.digest(), start);
        }
        Map<Long, UsedBitmap> used = new HashMap<>();
        for (TicketGroup group : manifest.groups()) {
            holders.put(group.index(), group.owner());
            used.put(group.index(), UsedBitmap.empty());
        }
        List<Long> tickets = new ArrayList<>();
        for (long ticket = 1; ticket <= TICKETS; ticket++) {
            if (random.nextInt(100) < 92) {
                tickets.add(ticket);
            }
        }
        Collections.shuffle(tickets, random);
        int handedOver = 0;
        for (int i = 0; i < tickets.size(); i++) {
            long ticket = tickets.get(i);
            TicketGroup group = manifest.groupOfTicket(ticket);
            int holder = holders.get(group.index());
            append(holder, Kind.ADMITTED, Ticket.idOf(manifest, ticket),
                    ByteBuffer.allocate(4).putInt((int) ticket).array());
            admittedBy.put(ticket, holder);
            used.compute(group.index(), (index, bits) -> bits.with(group.positionOf(ticket)));
            if (handedOver < HANDED_OVER && holder <= SCANNERS
                    && i >= handedOver * (tickets.size() / (2 * HANDED_OVER))) {
                handOver(group.index(), holder, SCANNERS + 1 + handedOver++ % SPARES,
                        used.get(group.index()), random);
            }
        }
        assertEquals(HANDED_OVER, handedOver);
    }

    private void handOver(long lane, int from, int to, UsedBitmap used, Random random)
            throws Exception {
        byte[] nonce = new byte[Grant.NONCE_SIZE];
        random.nextBytes(nonce);
        TransferRequest request = TransferRequest.create(
                manifest, lane, from, to, nonce, Venue.signer(to));
        append(to, Kind.REQUESTED, request.id(), request.encoded());
        Grant grant = Grant.create(manifest.digest(), lane, 1, from, to, nonce,
                new byte[Grant.DIGEST_SIZE], used.toByteArray());
        byte[] chain = GrantChain.of(SignedGrant.sign(grant, Venue.signer(from))).encoded();
        append(from, Kind.EXPORTED, grant.id(), chain);
        append(to, Kind.IMPORTED, grant.id(), chain);
        append(from, Kind.ACKNOWLEDGED, grant.id(),
                Receipt.create(grant, Venue.signer(to)).encoded());
        holders.put(lane, to);
    }

    private void append(int device, Kind kind, byte[] operationId, byte[] body) {
        List<JournalEntry> journal = journals.computeIfAbsent(device, id -> new ArrayList<>());
        journal.add(JournalEntry.after(journal.isEmpty() ? null : journal.get(journal.size() - 1),
                manifest, device, kind, operationId, body));
    }
}
