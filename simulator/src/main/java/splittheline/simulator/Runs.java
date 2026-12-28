package splittheline.simulator;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import splittheline.simulator.Run.Mode;
import splittheline.simulator.SimulatorException.Code;
import splittheline.simulator.view.ReplayView;
import splittheline.simulator.view.RunView;

/**
 * All runs of a server. It says who may use which run, keeps their number down and clears away what is
 * no longer used. An owner is whatever string the caller identifies a session by.
 *
 * <p>Its lock only guards the list. Creating, using and closing a run happens outside of it, so that a
 * slow run holds nobody else up.
 */
public final class Runs implements AutoCloseable {
    private static final int EXPIRED_REMEMBERED = 1_000;
    private static final Duration MINUTE = Duration.ofMinutes(1);

    /** @param run null while it is still being created */
    private record Slot(String owner, Run run) {}

    private final RunLimits limits;
    private final Clock clock;
    private final Diagnostics diagnostics;
    private final Workspace workspace;
    private final Map<String, Slot> slots = new LinkedHashMap<>();
    private final Deque<Instant> creations = new ArrayDeque<>();
    /** Owners of the latest expired runs, so that they can be told what became of them. */
    private final Map<String, String> expired = new LinkedHashMap<>() {
        private static final long serialVersionUID = 1L;

        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > EXPIRED_REMEMBERED;
        }
    };
    private boolean closed;

    /** @param storage a directory for the databases, which nothing else may use */
    public Runs(Path storage, RunLimits limits, Clock clock, Diagnostics diagnostics)
            throws IOException {
        this.limits = limits;
        this.clock = clock;
        this.diagnostics = diagnostics;
        this.workspace = new Workspace(storage);
    }

    /** A guided run waits for its first milestone. A sandbox starts with the event open. */
    public RunView create(String owner, Mode mode) {
        return create(owner, mode, List.of(), null);
    }

    /** A new sandbox in which everything has happened that had happened in a run by some step. */
    public RunView branch(String owner, String runId, int step) {
        return create(owner, Mode.SANDBOX, find(owner, runId).actionsUpTo(step), null);
    }

    /** Replaces a run with a new one of the same kind. If that fails, the old one is still there. */
    public RunView reset(String owner, String runId) {
        RunView fresh = create(owner, find(owner, runId).mode(), List.of(), runId);
        Slot old = release(runId);
        if (old == null) {
            // Somebody else has replaced it in the meantime. One replacement is enough.
            dispose(owner, fresh.id());
            throw new SimulatorException(Code.UNKNOWN_RUN, "there is no such run");
        }
        old.run().close();
        return fresh;
    }

    private RunView create(String owner, Mode mode, List<Action> before, String replaced) {
        String id = reserve(owner, replaced);
        Run run = null;
        try {
            run = new Run(id, mode, limits, clock, diagnostics, newSimulation(id));
            if (mode == Mode.SANDBOX) {
                run.repeat(before.isEmpty() ? List.of(new Action.OpenEvent()) : before);
            }
        } catch (IOException | RuntimeException e) {
            release(id);
            if (run != null) {
                run.close();
            }
            diagnostics.failed(id, null, "CREATE", e);
            throw new SimulatorException(Code.INTERNAL_FAILURE, "the run cannot be created");
        }
        occupy(id, owner, run);
        return run.describe();
    }

    /** Does a run's actions again from the beginning with new scanners, and compares. */
    public ReplayView replay(String owner, String runId) {
        Run run = find(owner, runId);
        List<Action> actions = run.actionsUpTo(null);
        List<String> original = run.semanticRecord();
        // It takes the run's own place for a moment, so that it works for a session with no room left.
        String id = reserve(owner, runId);
        try (Simulation again = newSimulation(id)) {
            actions.forEach(again::perform);
            return SemanticRecord.compare(original, SemanticRecord.of(again));
        } catch (IOException | RuntimeException e) {
            diagnostics.failed(id, null, "REPLAY", e);
            throw new SimulatorException(Code.INTERNAL_FAILURE, "the run cannot be repeated");
        } finally {
            release(id);
        }
    }

    private Simulation newSimulation(String id) throws IOException {
        return new Simulation(id, workspace.newDirectory(), diagnostics, Map.of());
    }

    /** @param replaced a run that will make room for the new one, or null */
    private synchronized String reserve(String owner, String replaced) {
        if (closed) {
            throw new SimulatorException(Code.WRONG_RUN_STATE, "the simulator is shutting down");
        }
        Instant now = clock.instant();
        while (!creations.isEmpty() && !creations.peek().plus(MINUTE).isAfter(now)) {
            creations.remove();
        }
        int freed = slots.containsKey(replaced) ? 1 : 0;
        if (slots.size() - freed >= limits.runs() || creations.size() >= limits.creationsPerMinute()) {
            throw new SimulatorException(
                    Code.LIMIT_REACHED, "TOO_MANY_RUNS", "the demonstration is busy");
        }
        long own = slots.values().stream().filter(slot -> slot.owner().equals(owner)).count();
        if (own - freed >= limits.runsPerSession()) {
            throw new SimulatorException(Code.LIMIT_REACHED, "TOO_MANY_RUNS_IN_SESSION",
                    "a session can have " + limits.runsPerSession() + " runs");
        }
        String id = UUID.randomUUID().toString();
        slots.put(id, new Slot(owner, null));
        creations.add(now);
        return id;
    }

    /** Gives up a place. Only one caller gets the run that was in it, and the others get null. */
    private synchronized Slot release(String id) {
        return slots.remove(id);
    }

    private void occupy(String id, String owner, Run run) {
        synchronized (this) {
            if (!closed) {
                slots.put(id, new Slot(owner, run));
                return;
            }
        }
        run.close();
        throw new SimulatorException(Code.WRONG_RUN_STATE, "the simulator is shutting down");
    }

    /** The run, if it is this owner's. Finding it counts as using it. */
    public Run find(String owner, String runId) {
        Run run;
        synchronized (this) {
            Slot slot = slots.get(runId);
            String owned = slot == null ? expired.get(runId) : slot.owner();
            if (owned == null || slot != null && slot.run() == null) {
                throw new SimulatorException(Code.UNKNOWN_RUN, "there is no such run");
            }
            if (!owned.equals(owner)) {
                throw new SimulatorException(
                        Code.RUN_ACCESS_DENIED, "this run belongs to another session");
            }
            run = slot == null ? null : slot.run();
        }
        if (run == null || run.isIdle()) {
            expire(runId);
            throw new SimulatorException(Code.RUN_EXPIRED,
                    "the run was not used for " + limits.idle().toMinutes() + " minutes");
        }
        run.touch();
        return run;
    }

    public void dispose(String owner, String runId) {
        Run run = find(owner, runId);
        release(runId);
        run.close();
    }

    /** Clears away every run that has been idle for too long, and says how many there were. */
    public int removeExpired() {
        Map<String, Run> candidates = new LinkedHashMap<>();
        synchronized (this) {
            slots.forEach((id, slot) -> {
                if (slot.run() != null) {
                    candidates.put(id, slot.run());
                }
            });
        }
        int removed = 0;
        for (Map.Entry<String, Run> candidate : candidates.entrySet()) {
            if (candidate.getValue().isIdle()) {
                expire(candidate.getKey());
                removed++;
            }
        }
        return removed;
    }

    private void expire(String runId) {
        Slot slot;
        synchronized (this) {
            slot = slots.remove(runId);
            if (slot != null) {
                expired.put(runId, slot.owner());
            }
        }
        if (slot != null && slot.run() != null) {
            slot.run().close();
        }
    }

    public synchronized int count() {
        return slots.size();
    }

    /** Ends every run and leaves nothing behind. */
    @Override
    public void close() throws IOException {
        List<Run> open = new ArrayList<>();
        synchronized (this) {
            closed = true;
            slots.values().stream().filter(slot -> slot.run() != null)
                    .forEach(slot -> open.add(slot.run()));
            slots.clear();
        }
        open.forEach(Run::close);
        workspace.close();
    }
}
