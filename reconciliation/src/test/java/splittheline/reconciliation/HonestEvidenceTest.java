package splittheline.reconciliation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import splittheline.core.Bytes;
import splittheline.core.FinalHead;
import splittheline.core.JournalEntry;
import splittheline.core.Venue;
import splittheline.core.scanner.Command;
import splittheline.core.scanner.Decision;
import splittheline.core.scanner.LocalSnapshot;
import splittheline.core.scanner.Outcome;
import splittheline.reconciliation.Report.Status;

/**
 * Real engines act at random, and any part of what they wrote is handed in. Whatever is missing, honest
 * phones must never be accused, and an incomplete event must never look clean.
 */
class HonestEvidenceTest {
    private static final int EVENTS = 40;
    private static final int COMMANDS = 60;
    private static final int PARTS = 60;

    @TempDir Path directory;

    @Test
    void anyPartOfHonestEvidenceIsIncompleteAndNeverContradictory() throws Exception {
        int reconciled = 0;
        int incomplete = 0;
        for (int seed = 0; seed < EVENTS; seed++) {
            Random random = new Random(seed);
            try (Field field = new Field(
                    new Venue(UUID.randomUUID(), 500, 2, 2, 2), directory)) {
                Set<Long> admitted = play(field, random);
                boolean closed = true;
                for (int device = 1; device <= 4; device++) {
                    closed &= field.close(device) == Outcome.CLOSED;
                }

                Report full = field.report();
                String where = "seed " + seed + " " + full.incidents();
                assertEquals(closed ? Status.RECONCILED : Status.INCOMPLETE, full.status(), where);
                assertEquals(admitted.size(), full.totals().admitted(), where);
                assertEquals(0, full.totals().admittedAgain(), where);
                assertEquals(0, full.totals().unexplained(), where);
                reconciled += closed ? 1 : 0;
                for (int part = 0; part < PARTS; part++) {
                    Map<Integer, DeviceEvidence> some = part(field.evidence(), random);
                    Report report = field.report(some);
                    boolean everything = size(some) == size(field.evidence());
                    assertEquals(everything && closed ? Status.RECONCILED : Status.INCOMPLETE,
                            report.status(), () -> where + " part " + report.incidents());
                    assertTrue(report.totals().admitted() <= admitted.size());
                    incomplete += report.status() == Status.INCOMPLETE ? 1 : 0;
                }
            }
        }
        assertTrue(reconciled > 5 && reconciled < EVENTS, "both kinds occur: " + reconciled);
        System.out.printf("evidence: %d honest events, %d reconciled in full, %d parts incomplete,"
                + " none contradictory%n", EVENTS, reconciled, incomplete);
    }

    private static Set<Long> play(Field field, Random random) throws Exception {
        List<Bytes> messages = new ArrayList<>();
        Set<Long> admitted = new HashSet<>();
        for (int i = 0; i < COMMANDS; i++) {
            Field.Phone phone = field.phone(1 + random.nextInt(4));
            long ticket = 1 + random.nextInt(500);
            // Requests are rarer, so that some events can be closed.
            Command command = switch (random.nextInt(12)) {
                case 0 -> new Command.Request(random.nextInt(4), 1 + random.nextInt(4));
                case 1, 2, 3, 4 -> messages.isEmpty() ? new Command.Admit(field.venue.ticket(ticket))
                        : anyUse(messages.get(random.nextInt(messages.size())), random);
                default -> new Command.Admit(field.venue.ticket(ticket));
            };
            Decision decision = phone.run(command);
            decision.message().ifPresent(messages::add);
            if (decision.admits()) {
                assertTrue(admitted.add(ticket));
            }
        }
        // Most volunteers finish what they have begun.
        if (random.nextInt(4) > 0) {
            for (int round = 0; round < 3; round++) {
                for (int id = 1; id <= 4; id++) {
                    for (LocalSnapshot.GroupView view : field.phone(id).view().groups()) {
                        for (LocalSnapshot.Message message : view.messages()) {
                            for (int use = 0; use < 3; use++) {
                                field.phone(message.to()).run(use(message.envelope(), use));
                            }
                        }
                    }
                }
            }
        }
        return admitted;
    }

    private static Command anyUse(Bytes message, Random random) {
        return use(message, random.nextInt(3));
    }

    private static Command use(Bytes message, int use) {
        return switch (use) {
            case 0 -> new Command.Export(message);
            case 1 -> new Command.Import(message);
            default -> new Command.Acknowledge(message);
        };
    }

    private static int size(Map<Integer, DeviceEvidence> evidence) {
        return evidence.values().stream()
                .mapToInt(one -> one.entries().size() + one.finalHeads().size()).sum();
    }

    /** Leaves out phones, single entries, ends of journals or signed ends. */
    private static Map<Integer, DeviceEvidence> part(
            Map<Integer, DeviceEvidence> evidence, Random random) {
        Map<Integer, DeviceEvidence> some = new HashMap<>();
        int lost = random.nextInt(30);
        evidence.forEach((device, full) -> {
            if (random.nextInt(6) == 0) {
                return;
            }
            List<JournalEntry> entries = new ArrayList<>(full.entries());
            entries.removeIf(entry -> random.nextInt(100) < lost);
            List<FinalHead> heads = random.nextInt(5) == 0 ? List.of() : full.finalHeads();
            some.put(device, new DeviceEvidence(entries, heads));
        });
        return some;
    }
}
