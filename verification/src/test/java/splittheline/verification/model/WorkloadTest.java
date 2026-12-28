package splittheline.verification.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import splittheline.verification.model.Generator.Sequence;

/**
 * Generated evenings at generated venues, one per seed. The ordinary build runs the first few seeds.
 * The {@code workload} task runs the full number.
 */
class WorkloadTest {
    private static final int SEQUENCES = Integer.getInteger("workload.sequences", 200);
    private static final long FIRST_SEED = Long.getLong("workload.seed", 0);
    private static final int COMMANDS = 50;
    private static final int THREADS =
            Math.max(1, Math.min(6, Runtime.getRuntime().availableProcessors() - 2));

    @TempDir Path directory;

    @Test
    void devicesFollowTheModelAndKeepTheRules() throws Exception {
        Statistics statistics = new Statistics();
        AtomicReference<Long> failure = new AtomicReference<>();
        long started = System.nanoTime();
        ExecutorService threads = Executors.newFixedThreadPool(THREADS);
        try {
            List<Future<?>> parts = new ArrayList<>();
            for (int part = 0; part < THREADS; part++) {
                int offset = part;
                parts.add(threads.submit(() -> {
                    for (long i = offset; i < SEQUENCES && failure.get() == null; i += THREADS) {
                        if (!passes(Generator.sequence(FIRST_SEED + i, COMMANDS), statistics)) {
                            failure.compareAndSet(null, FIRST_SEED + i);
                        }
                    }
                }));
            }
            for (Future<?> part : parts) {
                part.get();
            }
        } finally {
            threads.shutdownNow();
        }
        if (failure.get() != null) {
            explain(failure.get());
        }

        long seconds = (System.nanoTime() - started) / 1_000_000_000;
        String report = String.format(
                "evidence: %,d sequences of %d commands from seed %d in %d s on %d threads%n%s",
                statistics.get("sequences"), COMMANDS, FIRST_SEED, seconds, THREADS, statistics);
        System.out.println(report);
        Files.writeString(Files.createDirectories(Path.of("build", "workload"))
                .resolve(SEQUENCES + "-from-" + FIRST_SEED + ".txt"), report);
        assertEquals(SEQUENCES, statistics.get("sequences"));
        assertEquals(0, statistics.get("steps left out"));
        assertEquals(statistics.get("generated commands")
                + statistics.get("opening commands before them"), statistics.total("command "));
        // Guards against a generator that quietly stops doing anything interesting.
        assertTrue(statistics.get("transfers completed at hop 1") > SEQUENCES);
        assertTrue(statistics.get("transfers completed at hop 2") > SEQUENCES / 4);
        assertTrue(statistics.get("command ADMIT ADMITTED") > 10L * SEQUENCES);
    }

    private boolean passes(Sequence sequence, Statistics statistics) {
        try (SequenceRun run = new SequenceRun(
                sequence.setting(), directory, UnaryOperator.identity(), statistics, true)) {
            run.run(sequence.steps());
            statistics.add("generated commands", COMMANDS);
            statistics.add("opening commands before them", sequence.steps().size() - COMMANDS);
            return true;
        } catch (Violation e) {
            return false;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void explain(long seed) throws Exception {
        Sequence sequence = Generator.sequence(seed, COMMANDS);
        List<Step> steps = Shrinker.shrink(sequence.steps(), candidate -> !passes(
                new Sequence(sequence.setting(), candidate), new Statistics()));
        StringBuilder text = new StringBuilder("seed " + seed + " fails at " + sequence.setting());
        steps.forEach(step -> text.append(System.lineSeparator()).append(step));
        try (SequenceRun run = new SequenceRun(
                sequence.setting(), directory, UnaryOperator.identity(), new Statistics(),
                true)) {
            run.run(steps);
        } catch (Violation e) {
            fail(text.toString(), e);
        }
        fail(text.toString());
    }
}
