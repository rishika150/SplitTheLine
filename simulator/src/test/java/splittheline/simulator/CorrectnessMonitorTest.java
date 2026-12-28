package splittheline.simulator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import splittheline.simulator.CorrectnessMonitor.Entry;
import splittheline.simulator.CorrectnessMonitor.Finding;
import splittheline.simulator.CorrectnessMonitor.GroupState;
import splittheline.simulator.CorrectnessMonitor.Observation;
import splittheline.simulator.CorrectnessMonitor.Report;
import splittheline.simulator.CorrectnessMonitor.Rule;
import splittheline.simulator.CorrectnessMonitor.ScannerState;
import splittheline.simulator.CorrectnessMonitor.Status;

/**
 * Shows the monitor made-up observations that no real scanner would produce. They exist only here. The
 * monitor has to notice each one, and to be content with the honest ones.
 */
class CorrectnessMonitorTest {
    private static final String BLUE = "Blue 02";
    private static final GroupState HELD = new GroupState(true, false, Set.of());
    private static final GroupState HELD_145 = new GroupState(true, false, Set.of(145L));
    private static final GroupState SENT_145 = new GroupState(false, true, Set.of(145L));

    private final CorrectnessMonitor monitor =
            new CorrectnessMonitor(2, Map.of(BLUE, "A", "Blue 03", "B"));
    private final Map<String, ScannerState> scanners = new HashMap<>();
    private int step;

    @BeforeEach
    void start() {
        scanners.put("A", new ScannerState(true, Map.of(BLUE, HELD), Set.of()));
        scanners.put("B", new ScannerState(true, Map.of("Blue 03", HELD), Set.of()));
        scanners.put("E", new ScannerState(true, Map.of(), Set.of()));
        scanners.put("F", new ScannerState(true, Map.of(), Set.of()));
        assertEquals(Status.VERIFIED, observe(null).status());
        scanners.put("A", new ScannerState(true, Map.of(BLUE, HELD_145), Set.of(145L)));
        assertEquals(Status.VERIFIED, observe(new Entry("A", BLUE, 145)).status());
    }

    @Test
    void anHonestTransferIsFineEvenWhileNobodyHoldsTheGroup() {
        scanners.put("A", new ScannerState(true, Map.of(BLUE, SENT_145), Set.of(145L)));
        assertEquals(Status.VERIFIED, observe(null).status());
        scanners.put("E", new ScannerState(true, Map.of(BLUE, HELD_145), Set.of()));
        Report report = observe(null, null, Map.of(BLUE, List.of("A", "E")));
        assertEquals(Status.VERIFIED, report.status());
        assertEquals(Rule.values().length, report.findings().size());
    }

    @Test
    void twoHoldersAreNoticed() {
        scanners.put("E", new ScannerState(true, Map.of(BLUE, HELD_145), Set.of()));

        violated(observe(null), Rule.AT_MOST_ONE_HOLDER, "Blue 02 is held by A and E");
    }

    @Test
    void aSecondEntryIsNoticed() {
        violated(observe(new Entry("A", BLUE, 145)), Rule.ONE_ADMISSION_PER_TICKET, "145");
    }

    @Test
    void twoRecordsOfOneTicketAreNoticedEvenIfNobodyWasSeen() {
        scanners.put("B", new ScannerState(true, Map.of("Blue 03", HELD), Set.of(145L)));

        violated(observe(null), Rule.ONE_ADMISSION_PER_TICKET, "two scanners");
    }

    @Test
    void anUnrecordedEntryIsNoticed() {
        scanners.put("A", new ScannerState(true, Map.of(BLUE,
                new GroupState(true, false, Set.of(145L, 146L))), Set.of(145L)));

        violated(observe(new Entry("A", BLUE, 146)), Rule.ONE_ADMISSION_PER_TICKET, "not recorded");
    }

    @Test
    void aForgottenTicketIsNoticed() {
        scanners.put("A", new ScannerState(true, Map.of(BLUE, HELD), Set.of(145L)));

        violated(observe(null), Rule.USED_TICKETS_STAY_USED, "A");
    }

    @Test
    void aNewHolderWithoutTheHistoryIsNoticed() {
        scanners.put("A", new ScannerState(true, Map.of(BLUE, SENT_145), Set.of(145L)));
        scanners.put("E", new ScannerState(true, Map.of(BLUE, HELD), Set.of()));

        violated(observe(null), Rule.USED_TICKETS_STAY_USED, "E holds Blue 02");
    }

    @Test
    void aGroupTakenBackIsNoticed() {
        scanners.put("A", new ScannerState(true, Map.of(BLUE, SENT_145), Set.of(145L)));
        observe(null);
        scanners.put("A", new ScannerState(true, Map.of(BLUE, HELD_145), Set.of(145L)));

        violated(observe(null), Rule.FORMER_HOLDERS_STAY_LOCKED, "A took Blue 02 back");
    }

    @Test
    void anEntryWithoutAuthorityIsNoticed() {
        scanners.put("E", new ScannerState(true, Map.of(), Set.of(146L)));

        violated(observe(new Entry("E", BLUE, 146)), Rule.FORMER_HOLDERS_STAY_LOCKED,
                "without holding");
    }

    @Test
    void aChangeInAnotherGroupIsNoticed() {
        scanners.put("B", new ScannerState(true, Map.of("Blue 03",
                new GroupState(false, true, Set.of())), Set.of()));

        violated(observe(null), Rule.OTHER_GROUPS_UNAFFECTED, "Blue 03 changed at B");
    }

    @Test
    void aRepeatThatChangesSomethingIsNoticed() {
        scanners.put("A", new ScannerState(true, Map.of(BLUE, SENT_145), Set.of(145L)));

        violated(observe(null, "A", Map.of()), Rule.REPEATS_CHANGE_NOTHING, "Blue 02 at A");
    }

    @Test
    void pathsThatAreTooLongOrGoBackAreNoticed() {
        for (List<String> path : List.of(List.of("A", "E", "F", "B"), List.of("A", "E", "A"),
                List.of("B", "E"))) {
            CorrectnessMonitor fresh = new CorrectnessMonitor(2, Map.of(BLUE, "A"));
            violated(fresh.observe(new Observation(
                    1, BLUE, null, null, scanners, Map.of(BLUE, path))),
                    Rule.TRANSFERS_STAY_BOUNDED, String.join(" to ", path));
        }
    }

    /** A scanner that is off still holds its groups as far as anybody can tell. */
    @Test
    void anUnseenHolderIsNeitherFineNorReplaced() {
        scanners.put("A", new ScannerState(false, Map.of(BLUE, HELD_145), Set.of(145L)));
        Report unseen = observe(null);
        assertEquals(Status.INSUFFICIENT_EVIDENCE, unseen.status());
        assertEquals("A last held Blue 02, and cannot be observed",
                finding(unseen, Rule.AT_MOST_ONE_HOLDER).detail());
        assertEquals(Status.VERIFIED, finding(unseen, Rule.TRANSFERS_STAY_BOUNDED).status());

        scanners.put("E", new ScannerState(true, Map.of(BLUE, HELD_145), Set.of()));
        violated(observe(null), Rule.AT_MOST_ONE_HOLDER, "A and E");
    }

    @Test
    void aViolationIsNeverForgotten() {
        scanners.put("E", new ScannerState(true, Map.of(BLUE, HELD_145), Set.of()));
        observe(null);
        int when = step;
        observe(null);
        scanners.put("E", new ScannerState(true, Map.of(), Set.of()));

        Report later = observe(null);

        assertEquals(Status.VIOLATED, later.status());
        assertEquals(when, finding(later, Rule.AT_MOST_ONE_HOLDER).step());
        assertNull(finding(later, Rule.TRANSFERS_STAY_BOUNDED).step());
    }

    private Report observe(Entry entry) {
        return observe(entry, null, Map.of());
    }

    private Report observe(Entry entry, String repeatReader, Map<String, List<String>> paths) {
        step++;
        return monitor.observe(new Observation(
                step, BLUE, entry, repeatReader, Map.copyOf(scanners), paths));
    }

    private static void violated(Report report, Rule rule, String detail) {
        assertEquals(Status.VIOLATED, report.status());
        Finding finding = finding(report, rule);
        assertEquals(Status.VIOLATED, finding.status(), report.toString());
        assertTrue(finding.detail().contains(detail), finding.detail());
    }

    private static Finding finding(Report report, Rule rule) {
        return report.findings().stream().filter(f -> f.rule() == rule).findFirst().orElseThrow();
    }
}
