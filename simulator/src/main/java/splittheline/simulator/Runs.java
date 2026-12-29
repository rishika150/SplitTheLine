package splittheline.simulator;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Predicate;
import java.util.function.Supplier;
import splittheline.core.scanner.StoreException;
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

    /** What somebody has asked for. The same request with the same ID gets the same run. */
    private record Request(Mode mode, String from, Integer step, String replaced) {}

    /** @param fresh whether this call has made the run, and not an earlier one with the same request */
    private record Result(Run run, boolean fresh) {}

    /** @param before what is carried out before anybody gets the run */
    private record Beginning(RunView.Origin origin, List<Action> before) {
        static final Beginning EMPTY = new Beginning(null, List.of());

        static Beginning at(RunView.Origin origin, Run source) {
            return new Beginning(origin, source.actionsUpTo(origin.step()));
        }
    }

    /**
     * @param requestId null if the caller did not give one
     * @param made completed once the run is there, or cannot be made
     */
    private record Slot(String owner, String requestId, Request request,
            CompletableFuture<Run> made) {
        /** Null while it is still being created. */
        Run run() {
            return made.isDone() && !made.isCompletedExceptionally() ? made.join() : null;
        }
    }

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

    /**
     * A guided run waits for its first milestone. A sandbox starts with the event open.
     *
     * @param requestId names this request, so that it can be sent again if its answer was lost. As long
     *     as the run is there, its owner gets the same one. Null for a request that is never repeated
     */
    public RunView create(String owner, Mode mode, String requestId) {
        return create(owner, requestId, new Request(mode, null, null, null),
                () -> Beginning.EMPTY).run().describe();
    }

    /**
     * A new sandbox in which everything has happened that had happened in a run by some step. If that run
     * is a copy itself, both began in the same place, and a reset of either goes back there.
     */
    public RunView branch(String owner, String runId, int step, String requestId) {
        return create(owner, requestId, new Request(Mode.SANDBOX, runId, step, null),
                () -> {
                    Run source = find(owner, runId);
                    RunView.Origin first = source.origin();
                    boolean later = first != null && step >= first.step();
                    return new Beginning(later ? first : new RunView.Origin(runId, step),
                            source.actionsUpTo(step));
                }).run().describe();
    }

    /**
     * Replaces a run with a new one of the same kind. A copy goes back to where it was made, and does not
     * need the run that it was copied from for that. If this fails, the old one is still there.
     */
    public RunView reset(String owner, String runId, String requestId) {
        Run replaced;
        try {
            replaced = find(owner, runId);
        } catch (SimulatorException e) {
            // This very request may have replaced it already.
            Run repeated = earlier(owner, requestId, request -> runId.equals(request.replaced()));
            if (repeated == null) {
                throw e;
            }
            return repeated.describe();
        }
        RunView.Origin origin = replaced.origin();
        Result made = create(owner, requestId, new Request(replaced.mode(), null, null, runId),
                () -> origin == null ? Beginning.EMPTY : Beginning.at(origin, replaced));
        RunView fresh = made.run().describe();
        if (!made.fresh()) {
            return fresh; // Whoever has made it also removes the old one.
        }
        Slot old = release(runId);
        if (old == null) {
            // Another request has replaced it in the meantime. One replacement is enough.
            dispose(owner, fresh.id());
            throw new SimulatorException(Code.UNKNOWN_RUN, "there is no such run");
        }
        old.run().close();
        return fresh;
    }

    /** @param beginning only asked for if the run has to be made */
    private Result create(String owner, String requestId, Request request,
            Supplier<Beginning> beginning) {
        Run repeated = earlier(owner, requestId, request::equals);
        if (repeated != null) {
            return new Result(repeated, false);
        }
        Beginning start;
        try {
            start = beginning.get();
        } catch (SimulatorException e) {
            // What it starts from has gone just now, and the same request may have been the reason.
            Run other = earlier(owner, requestId, request::equals);
            if (other == null) {
                throw e;
            }
            return new Result(other, false);
        }
        Slot slot = new Slot(owner, requestId, request, new CompletableFuture<>());
        if (request.replaced() == null) {
            makeRoom();
        }
        String id = reserve(slot, request.replaced());
        if (id == null) {
            // The same request has arrived twice at once, and the other one was a little quicker.
            return create(owner, requestId, request, beginning);
        }
        Run run = null;
        try {
            run = new Run(id, request.mode(), start.origin(), limits, clock, diagnostics, newSimulation(id));
            if (request.mode() == Mode.SANDBOX) {
                run.repeat(start.before().isEmpty()
                        ? List.of(new Action.OpenEvent()) : start.before());
            }
        } catch (IOException | RuntimeException e) {
            release(id);
            if (run != null) {
                run.close();
            }
            diagnostics.failed(id, null, "CREATE", e);
            SimulatorException failure = new SimulatorException(
                    Code.INTERNAL_FAILURE, "the run cannot be created");
            slot.made().completeExceptionally(failure);
            throw failure;
        }
        occupy(slot, run);
        return new Result(run, true);
    }

    /** The run that this request has made already, or null. Waits for one that is being made. */
    private Run earlier(String owner, String requestId, Predicate<Request> same) {
        if (requestId == null) {
            return null;
        }
        Map.Entry<String, Slot> found;
        synchronized (this) {
            found = slots.entrySet().stream().filter(entry -> isFrom(entry.getValue(), owner, requestId))
                    .findAny().map(Map.Entry::copyOf).orElse(null);
        }
        if (found == null) {
            return null;
        }
        if (!same.test(found.getValue().request())) {
            throw new SimulatorException(
                    Code.COMMAND_ID_CONFLICT, "this ID was used to ask for something else");
        }
        try {
            found.getValue().made().join();
            return find(owner, found.getKey());
        } catch (CompletionException e) {
            throw new SimulatorException(Code.INTERNAL_FAILURE, "the run cannot be created");
        } catch (SimulatorException e) {
            // It has just expired or been removed, so the request is a new one.
            return null;
        }
    }

    private static boolean isFrom(Slot slot, String owner, String requestId) {
        return slot.owner().equals(owner) && requestId.equals(slot.requestId());
    }

    /** Does a run's actions again from the beginning with new scanners, and compares. */
    public ReplayView replay(String owner, String runId) {
        Run run = find(owner, runId);
        List<Action> actions = run.actionsUpTo(null);
        List<String> original = run.semanticRecord();
        // It takes the run's own place for a moment, so that it works for a session with no room left.
        String id = reserve(new Slot(owner, null, null, new CompletableFuture<>()), runId);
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

    /**
     * @param replaced a run that will make room for the new one, or null
     * @return null if there is a place for the same request already
     */
    private synchronized String reserve(Slot slot, String replaced) {
        if (closed) {
            throw new SimulatorException(Code.WRONG_RUN_STATE, "the simulator is shutting down");
        }
        if (slot.requestId() != null && slots.values().stream()
                .anyMatch(other -> isFrom(other, slot.owner(), slot.requestId()))) {
            return null;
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
        long own = slots.values().stream()
                .filter(other -> other.owner().equals(slot.owner())).count();
        if (own - freed >= limits.runsPerSession()) {
            throw new SimulatorException(Code.LIMIT_REACHED, "TOO_MANY_RUNS_IN_SESSION",
                    "a session can have " + limits.runsPerSession() + " runs");
        }
        String id = UUID.randomUUID().toString();
        slots.put(id, slot);
        creations.add(now);
        return id;
    }

    /** Gives up a place. Only one caller gets the run that was in it, and the others get null. */
    private synchronized Slot release(String id) {
        return slots.remove(id);
    }

    /** Only now can anybody find the run. */
    private void occupy(Slot slot, Run run) {
        SimulatorException refused;
        synchronized (this) {
            if (!closed) {
                slot.made().complete(run);
                return;
            }
            refused = new SimulatorException(Code.WRONG_RUN_STATE, "the simulator is shutting down");
        }
        run.close();
        slot.made().completeExceptionally(refused);
        throw refused;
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
                    "the run was not used for too long");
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

    /** If every place is taken, the run that was not used for longest goes, unless that is not long. */
    private void makeRoom() {
        Map<String, Run> all = new HashMap<>();
        synchronized (this) {
            if (slots.size() < limits.runs()) {
                return;
            }
            slots.forEach((id, slot) -> {
                if (slot.run() != null) {
                    all.put(id, slot.run());
                }
            });
        }
        Map<String, Instant> used = new HashMap<>();
        all.forEach((id, run) -> used.put(id, run.lastUsed()));
        Instant longAgo = clock.instant().minus(limits.idleWhenFull());
        used.entrySet().stream().min(Map.Entry.comparingByValue())
                .filter(oldest -> !oldest.getValue().isAfter(longAgo))
                .ifPresent(oldest -> expire(oldest.getKey()));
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

    /** Everything that a session has. Looking at the list does not count as using a run. */
    public List<RunView> of(String owner) {
        List<Run> own;
        synchronized (this) {
            own = slots.values().stream()
                    .filter(slot -> slot.owner().equals(owner) && slot.run() != null)
                    .map(Slot::run).toList();
        }
        return own.stream().filter(run -> !run.isIdle()).map(Run::describe).toList();
    }

    /** Whether a new run could keep its records. It says nothing about free places. */
    public boolean isWorking() {
        try {
            workspace.check();
            return true;
        } catch (IOException | StoreException | RuntimeException | LinkageError e) {
            diagnostics.failed("health", null, "STORAGE", e instanceof Exception cause
                    ? cause : new IllegalStateException(e));
            return false;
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
