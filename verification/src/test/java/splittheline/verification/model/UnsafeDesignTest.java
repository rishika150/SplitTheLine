package splittheline.verification.model;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.nio.file.Path;
import java.util.List;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import splittheline.core.scanner.ScannerStore;
import splittheline.verification.model.Generator.Sequence;
import splittheline.verification.model.UnsafeStore.Design;

/**
 * Checks the checker. Generated sequences must expose each unsafe design through the safety rules
 * alone, without the model's predictions, and the real engine must survive the same steps.
 */
class UnsafeDesignTest {
    private static final int ENOUGH_SEEDS = 100;

    @TempDir Path directory;

    @Test
    void restoringWithoutAReceiptIsCaught() throws Exception {
        caught(Design.RESTORE_WITHOUT_RECEIPT, 3, "holders", "come back", "changed something");
    }

    @Test
    void forgettingUsedTicketsIsCaught() throws Exception {
        caught(Design.FORGET_USED_TICKETS, 4, "does not know that");
    }

    @Test
    void reapplyingGrantsIsCaught() throws Exception {
        caught(Design.REAPPLY_GRANTS, 5, "has become unused", "does not know that");
    }

    /** The shortest failures of these designs, kept for the real engine. */
    @Test
    void theRealEngineSurvivesTheKnownCounterexamples() throws Exception {
        Setting setting = new Setting(250, 1, 2, 2);
        List<String> start = List.of("START 1 0 0 0 NONE", "START 2 0 0 0 NONE",
                "START 3 0 0 0 NONE");
        // No receipt, a restart, and the same ticket at both devices.
        survives(setting, start, "REQUEST 2 1 1 0 NONE", "EXPORT 1 1 1 2 NONE",
                "IMPORT 2 1 1 0 NONE", "RESTART 1 0 0 0 NONE", "ADMIT 1 146 0 0 NONE",
                "ADMIT 2 146 0 0 NONE");
        // A ticket used before the transfer.
        survives(setting, start, "ADMIT 1 145 0 0 NONE", "REQUEST 2 1 1 0 NONE",
                "EXPORT 1 1 1 2 NONE", "IMPORT 2 1 1 0 NONE", "ADMIT 2 145 0 0 NONE");
        // The grant shown again after the ticket was used, and again after moving on.
        survives(setting, start, "REQUEST 2 1 1 0 NONE", "EXPORT 1 1 1 2 NONE",
                "IMPORT 2 1 1 0 NONE", "ADMIT 2 146 0 0 NONE", "IMPORT 2 1 1 0 NONE",
                "ADMIT 2 146 0 0 NONE", "REQUEST 3 1 2 0 NONE", "EXPORT 2 1 2 3 NONE",
                "IMPORT 2 1 1 0 NONE", "ADMIT 2 147 0 0 NONE", "IMPORT 3 1 2 0 NONE",
                "ADMIT 3 146 0 0 NONE", "ADMIT 3 147 0 0 NONE");
    }

    private void survives(Setting setting, List<String> start, String... lines) throws Exception {
        List<Step> steps = SequenceRun.parse(start);
        steps.addAll(SequenceRun.parse(List.of(lines)));
        Statistics statistics = new Statistics();
        run(setting, steps, UnaryOperator.identity(), true, statistics);
        assertTrue(statistics.total("command ") == steps.size(), "every step must take place");
    }

    private void caught(Design design, int fewestSteps, String... signs) throws Exception {
        UnaryOperator<ScannerStore> unsafe = store -> new UnsafeStore(store, design);
        for (long seed = 0; seed < ENOUGH_SEEDS; seed++) {
            Sequence sequence = Generator.sequence(seed, 50);
            if (passes(sequence.setting(), sequence.steps(), unsafe, signs)) {
                continue;
            }
            List<Step> shortest = Shrinker.shrink(sequence.steps(),
                    candidate -> !passes(sequence.setting(), candidate, unsafe, signs));
            Violation violation = assertThrows(Violation.class, () ->
                    run(sequence.setting(), shortest, unsafe, false, new Statistics()));
            long commands = shortest.stream().filter(s -> s.op() != Step.Op.START).count();
            System.out.println("evidence: " + design + " caught by seed " + seed + ", shrunk to "
                    + commands + " commands after starting: " + shortest.stream()
                            .filter(s -> s.op() != Step.Op.START).toList()
                    + ", " + violation.getMessage());
            assertTrue(commands >= fewestSteps && commands <= fewestSteps + 2,
                    "an unexpected counterexample: " + shortest);
            run(sequence.setting(), shortest, UnaryOperator.identity(), true, new Statistics());
            return;
        }
        fail(design + " was not noticed");
    }

    /** Only the named rule counts. A failed restart, for example, would prove something else. */
    private boolean passes(
            Setting setting, List<Step> steps, UnaryOperator<ScannerStore> storage,
            String... signs) {
        try {
            run(setting, steps, storage, false, new Statistics());
            return true;
        } catch (Violation e) {
            for (String sign : signs) {
                if (e.getMessage().contains(sign)) {
                    return false;
                }
            }
            return true;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void run(
            Setting setting, List<Step> steps, UnaryOperator<ScannerStore> storage,
            boolean predicting, Statistics statistics) throws Exception {
        try (SequenceRun run =
                new SequenceRun(setting, directory, storage, statistics, predicting)) {
            run.run(steps);
        }
    }
}
