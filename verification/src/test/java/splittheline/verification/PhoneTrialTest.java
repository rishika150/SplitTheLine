package splittheline.verification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static splittheline.core.Venue.BLUE_02;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import splittheline.core.TicketGroup;
import splittheline.core.Venue;
import splittheline.core.scanner.Outcome;
import splittheline.reconciliation.DeviceEvidence;
import splittheline.reconciliation.Reconciliation;
import splittheline.reconciliation.Report;

/** What the organizer has to see at the end of the events in docs/phone-trial.md. */
class PhoneTrialTest {
    private static final int A = 1;
    private static final int B = 2;
    private static final int C = 3;

    @TempDir Path directory;

    @Test
    void oneScannerHasEveryLaneOfTheTrial() {
        List<TicketGroup> lanes = new Venue(UUID.randomUUID(), 500, 1, 2, 2).manifest().groups();
        assertEquals(List.of("Blue 01 1 to 125", "Blue 02 126 to 250", "Blue 03 251 to 375", "Blue 04 376 to 500"),
                lanes.stream().map(lane -> lane.label() + " " + lane.firstTicket() + " to "
                        + lane.lastTicket()).toList());
        assertTrue(lanes.stream().allMatch(lane -> lane.owner() == A));
    }

    @Test
    void twoPhones() throws Exception {
        try (Phones phones = new Phones(new Venue(UUID.randomUUID(), 500, 1, 1, 2), directory)) {
            admit(phones, A, 145);
            phones.handOver(BLUE_02, A, B);
            admit(phones, B, 146);
            admit(phones, A, 1);
            phones.handOver(BLUE_02 + 1, A, B);
            assertEquals(List.of(3, 2), result(phones, List.of(B, A)));
        }
    }

    @Test
    void threePhones() throws Exception {
        try (Phones phones = new Phones(new Venue(UUID.randomUUID(), 500, 1, 2, 2), directory)) {
            admit(phones, A, 145);
            phones.handOver(BLUE_02, A, B);
            admit(phones, B, 146);
            phones.handOver(BLUE_02, B, C);
            admit(phones, C, 147);
            assertEquals(List.of(3, 2), result(phones, List.of(C, B, A)));
        }
    }

    private static void admit(Phones phones, int device, int ticket) throws Exception {
        assertEquals(Outcome.ADMITTED, phones.get(device).admit(ticket).outcome());
    }

    /** Closes every phone, hands the evidence in one after the other, and counts admissions and handovers. */
    private static List<Integer> result(Phones phones, List<Integer> order) throws Exception {
        Map<Integer, DeviceEvidence> evidence = new HashMap<>();
        Report report = null;
        for (int device : order) {
            assertEquals(Outcome.CLOSED, phones.get(device).finish().outcome());
            evidence.put(device, phones.get(device).evidence());
            report = Reconciliation.of(phones.venue.manifest(), evidence);
            assertEquals(evidence.size() == order.size() ? Report.Status.RECONCILED : Report.Status.INCOMPLETE,
                    report.status());
        }
        assertEquals(0, report.totals().admittedAgain());
        return List.of(report.totals().admitted(),
                report.lanes().stream().mapToInt(lane -> lane.transfers().size()).sum());
    }
}
