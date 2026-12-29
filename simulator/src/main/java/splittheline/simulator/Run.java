package splittheline.simulator;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Stream;
import splittheline.core.Device;
import splittheline.core.TicketGroup;
import splittheline.simulator.GuidedScenario.Milestone;
import splittheline.simulator.SimulatorException.Code;
import splittheline.simulator.StepRecord.Observed;
import splittheline.simulator.view.ActionView;
import splittheline.simulator.view.ActionsView;
import splittheline.simulator.view.CommandView;
import splittheline.simulator.view.LocalTraceView;
import splittheline.simulator.view.ObserverView;
import splittheline.simulator.view.RecordsView;
import splittheline.simulator.view.RunView;
import splittheline.simulator.view.ScannerView;
import splittheline.simulator.view.ServerView;
import splittheline.simulator.view.StepView;
import splittheline.simulator.view.TraceEntry;
import splittheline.simulator.view.TraceView;

/**
 * One visitor's simulation and the commands given to it.
 *
 * <p>Every method holds the run's lock from beginning to end, so commands take effect one at a time
 * in the order in which they get it, however many browser tabs there are. A command names the step it
 * was made for, and is refused if another one got there first.
 */
public final class Run {
    public enum Mode { GUIDED, SANDBOX }

    enum Status {
        ACTIVE,
        /** The guided scenario has reached its end. */
        COMPLETED,
        /** A scanner did not do what the guided scenario expected. */
        SCENARIO_FAILED,
        /** The simulator itself failed. */
        BROKEN,
        CLOSED
    }

    private record Handled(Object request, CommandView response) {}

    private record Request(int expectedStep, Action action) {}

    /** How a milestone went, and the step it ended with. */
    private record Played(int step, List<ObserverView.Expectation> results) {}

    private final String id;
    private final Mode mode;
    /** Null unless this run began as a copy. */
    private final RunView.Origin origin;
    private final RunLimits limits;
    private final Clock clock;
    private final Diagnostics diagnostics;
    private final Simulation simulation;
    private final Map<String, Handled> handled = new HashMap<>();
    private final List<Played> played = new ArrayList<>();
    private Status status = Status.ACTIVE;
    /** Read without waiting for a command that is being carried out. */
    private volatile Instant lastUsed;

    Run(String id, Mode mode, RunView.Origin origin, RunLimits limits, Clock clock, Diagnostics diagnostics,
            Simulation simulation) {
        this.id = id;
        this.mode = mode;
        this.origin = origin;
        this.limits = limits;
        this.clock = clock;
        this.diagnostics = diagnostics;
        this.simulation = simulation;
        this.lastUsed = clock.instant();
    }

    /** Carries out one free action. */
    public synchronized CommandView execute(
            String commandId, int expectedStep, ActionView requested) {
        Action action = Actions.parse(requested);
        return once(commandId, new Request(expectedStep, action), expectedStep, () -> {
            if (mode == Mode.GUIDED) {
                throw new SimulatorException(Code.WRONG_RUN_STATE,
                        "a guided run only takes its own next milestone");
            }
            if (simulation.latest().step() >= limits.steps()) {
                throw new SimulatorException(Code.LIMIT_REACHED,
                        "this run has used all of its " + limits.steps() + " steps");
            }
            simulation.perform(action);
        });
    }

    /** Plays the next milestone of a guided run. */
    public synchronized CommandView advance(String commandId, int expectedStep) {
        return once(commandId, new Request(expectedStep, null), expectedStep, () -> {
            if (mode != Mode.GUIDED) {
                throw new SimulatorException(
                        Code.WRONG_RUN_STATE, "a sandbox has no milestones");
            }
            playNext();
        });
    }

    private void playNext() {
        Milestone milestone = GuidedScenario.MILESTONES.get(played.size());
        GuidedScenario.Story story = new GuidedScenario.Story(simulation);
        try {
            milestone.play().accept(story);
            if (milestone.number() == GuidedScenario.MILESTONES.size()) {
                status = Status.COMPLETED;
            }
        } catch (GuidedScenario.UnmetException e) {
            status = Status.SCENARIO_FAILED;
        } finally {
            played.add(new Played(simulation.latest().step(), story.results()));
        }
    }

    /**
     * Gives a command its effect once. A repetition is recognised before anything else is looked at,
     * because by then its expected step is always out of date.
     */
    private CommandView once(
            String commandId, Request request, int expectedStep, Runnable command) {
        Handled earlier = handled.get(commandId);
        if (earlier != null) {
            if (!earlier.request().equals(request)) {
                throw new SimulatorException(Code.COMMAND_ID_CONFLICT,
                        "this command ID was used for something else");
            }
            return earlier.response();
        }
        if (status != Status.ACTIVE) {
            throw new SimulatorException(
                    Code.WRONG_RUN_STATE, status.name(), "this run takes no more commands");
        }
        StepRecord before = simulation.latest();
        if (expectedStep != before.step()) {
            throw new SimulatorException(Code.STALE_COMMAND,
                    "the run is at step " + before.step() + " and not at " + expectedStep);
        }
        try {
            command.run();
        } catch (Simulation.BrokenException e) {
            status = Status.BROKEN;
            diagnostics.failed(id, null, Status.BROKEN.name(), e);
            throw new SimulatorException(Code.INTERNAL_FAILURE, "the simulation has failed");
        }
        List<TraceEntry> events = new Projection(simulation, simulation.latest())
                .observerEvents(before.lastEvent());
        CommandView response =
                new CommandView(commandId, before.step(), describe(), events);
        handled.put(commandId, new Handled(request, response));
        return response;
    }

    /** Carries out what another run did, before this one is handed to anybody. */
    synchronized void repeat(List<Action> actions) {
        actions.forEach(simulation::perform);
    }

    public synchronized RunView describe() {
        boolean guided = mode == Mode.GUIDED;
        return new RunView(id, mode.name(), status.name(), simulation.latest().step(),
                limits.steps(), guided ? played.size() : null,
                guided ? GuidedScenario.MILESTONES.size() : null, origin,
                lastUsed.plus(limits.idle()));
    }

    /** @param step null for the present */
    public synchronized ObserverView observer(Integer step) {
        StepRecord record = at(step);
        return new Projection(simulation, record).observer(guide(record));
    }

    /** @param since the view says how much of it is newer than this step */
    public synchronized ScannerView scanner(String name, Integer step, int since) {
        return new Projection(simulation, at(step)).scanner(scannerId(name), since);
    }

    /** @param since the view says how much of it is newer than this step */
    public synchronized ServerView server(Integer step, int since) {
        return new Projection(simulation, at(step)).server(since);
    }

    /** @param after leaves out the observer's events up to this sequence */
    public synchronized TraceView observerTrace(Integer step, int after) {
        StepRecord record = at(step);
        return new TraceView(Projection.OBSERVER, record.step(),
                new Projection(simulation, record).observerEvents(after));
    }

    public synchronized LocalTraceView scannerTrace(String name, Integer step, int since) {
        return new Projection(simulation, at(step)).scannerTrace(scannerId(name), since);
    }

    public synchronized LocalTraceView serverTrace(Integer step, int since) {
        return new Projection(simulation, at(step)).serverTrace(since);
    }

    /** The signed records that a perspective has, read and checked again by the protocol's own code. */
    public synchronized RecordsView observerRecords(Integer step) {
        return new RecordReader(simulation, at(step)).observer();
    }

    public synchronized RecordsView scannerRecords(String name, Integer step) {
        return new RecordReader(simulation, at(step)).scanner(scannerId(name));
    }

    public synchronized RecordsView serverRecords(Integer step) {
        return new RecordReader(simulation, at(step)).server();
    }

    private ObserverView.Guide guide(StepRecord record) {
        if (mode != Mode.GUIDED) {
            return null;
        }
        List<ObserverView.Milestone> milestones = new ArrayList<>();
        int completed = 0;
        boolean failed = false;
        for (Milestone milestone : GuidedScenario.MILESTONES) {
            Played done = milestone.number() <= played.size()
                    ? played.get(milestone.number() - 1) : null;
            boolean reached = done != null && done.step() <= record.step();
            if (reached) {
                completed++;
                failed |= done.results().stream().anyMatch(result -> !result.met());
            }
            milestones.add(new ObserverView.Milestone(milestone.number(), milestone.id(),
                    milestone.name(), milestone.decision(), reached ? done.step() : null,
                    reached ? done.results() : List.of()));
        }
        String progress = failed ? "FAILED"
                : completed == milestones.size() ? "COMPLETED" : "IN_PROGRESS";
        return new ObserverView.Guide(progress, completed, milestones);
    }

    /** Every action so far, with what it changed. */
    public synchronized List<StepView> steps() {
        List<StepView> steps = new ArrayList<>();
        List<StepRecord> history = simulation.history();
        for (int i = 1; i < history.size(); i++) {
            StepRecord before = history.get(i - 1);
            StepRecord after = history.get(i);
            boolean quiet = before.lastEvent() == after.lastEvent();
            steps.add(new StepView(after.step(), Actions.view(after.action()),
                    milestoneOf(after.step()), quiet ? null : before.lastEvent() + 1,
                    after.lastEvent(), changes(before, after)));
        }
        return steps;
    }

    private Integer milestoneOf(int step) {
        for (int number = 1; number <= played.size(); number++) {
            if (step <= played.get(number - 1).step()) {
                return number;
            }
        }
        return null;
    }

    private List<StepView.Change> changes(StepRecord before, StepRecord after) {
        List<StepView.Change> changes = new ArrayList<>();
        for (int scanner : new TreeSet<>(after.scanners().keySet())) {
            Observed old = before.scanners().get(scanner);
            Observed now = after.scanners().get(scanner);
            for (TicketGroup group : simulation.manifest().groups()) {
                String from = Simulation.statusIn(old, group);
                String to = Simulation.statusIn(now, group);
                int usedBefore = used(old, group);
                int usedAfter = used(now, group);
                if (!from.equals(to) || usedBefore != usedAfter) {
                    changes.add(new StepView.Change(SyntheticEvent.nameOf(scanner),
                            group.label(), from, to, usedBefore, usedAfter));
                }
            }
        }
        return changes;
    }

    private static int used(Observed scanner, TicketGroup group) {
        return scanner.snapshot().group(group.index())
                .map(view -> Simulation.usedTickets(view).size()).orElse(0);
    }

    /** Every kind of action with everything it could be done to, and whether that is possible. */
    public synchronized ActionsView actions() {
        List<String> scanners = simulation.manifest().devices().stream()
                .map(device -> SyntheticEvent.nameOf(device.id())).toList();
        List<ActionsView.Option> options = new ArrayList<>();
        for (Device device : simulation.manifest().devices()) {
            String name = SyntheticEvent.nameOf(device.id());
            options.add(open("SCAN", name, new Action.Scan(name, 1)));
            if (device.role() == Device.Role.SPARE) {
                options.add(open("REQUEST_TRANSFER", name, new Action.RequestTransfer(
                        name, simulation.manifest().group(0).label(), name)));
            }
            for (Action action : List.of(new Action.Disconnect(name),
                    new Action.Reconnect(name), new Action.Restart(name),
                    new Action.PowerOff(name), new Action.PowerOn(name), new Action.Lose(name),
                    new Action.Close(name), new Action.Upload(name))) {
                options.add(option(Actions.view(action), action));
            }
        }
        for (Message message : simulation.latest().messages()) {
            for (Action action : List.of(new Action.Deliver(message.id(), null),
                    new Action.Drop(message.id()), new Action.Delay(message.id(), 1))) {
                options.add(option(Actions.view(action), action));
            }
            if (message.type() == Message.Type.REQUEST) {
                Action commit = new Action.CommitTransfer(
                        SyntheticEvent.nameOf(message.to()), message.id());
                options.add(option(Actions.view(commit), commit));
            }
        }
        boolean accepted = mode == Mode.SANDBOX && status == Status.ACTIVE
                && simulation.latest().step() < limits.steps();
        return new ActionsView(simulation.latest().step(), accepted,
                new ActionsView.Choices(1, simulation.manifest().ticketCount(),
                        simulation.manifest().groups().stream().map(TicketGroup::label).toList(),
                        scanners, Simulation.LONGEST_DELAY, Stream.of(Forgery.values())
                                .map(one -> new ActionsView.Forged(one.name(), one.kind().name()))
                                .toList()), options);
    }

    /** An option whose ticket or group is still to be chosen. */
    private ActionsView.Option open(String type, String scanner, Action example) {
        return option(
                new ActionView(type, scanner, null, null, null, null, null, null), example);
    }

    private ActionsView.Option option(ActionView view, Action action) {
        String obstacle = simulation.obstacle(action).map(Enum::name).orElse(null);
        return new ActionsView.Option(view, obstacle == null, obstacle);
    }

    /** The actions up to a step, for carrying them out again somewhere else. */
    synchronized List<Action> actionsUpTo(Integer step) {
        return simulation.history().subList(1, at(step).step() + 1).stream()
                .map(StepRecord::action).toList();
    }

    synchronized List<String> semanticRecord() {
        requireOpen();
        return SemanticRecord.of(simulation);
    }

    Mode mode() {
        return mode;
    }

    /** Null unless this run began as a copy. */
    RunView.Origin origin() {
        return origin;
    }

    synchronized void touch() {
        lastUsed = clock.instant();
    }

    synchronized boolean isIdle() {
        return !clock.instant().isBefore(lastUsed.plus(limits.idle()));
    }

    Instant lastUsed() {
        return lastUsed;
    }

    /** Waits for a command in progress, then gives everything back. */
    synchronized void close() {
        if (status != Status.CLOSED) {
            status = Status.CLOSED;
            handled.clear();
            simulation.close();
        }
    }

    private StepRecord at(Integer step) {
        requireOpen();
        int latest = simulation.latest().step();
        if (step != null && (step < 0 || step > latest)) {
            throw new SimulatorException(
                    Code.INVALID_REQUEST, "this run has steps 0 to " + latest);
        }
        return step == null ? simulation.latest() : simulation.at(step);
    }

    private void requireOpen() {
        if (status == Status.CLOSED) {
            throw new SimulatorException(Code.UNKNOWN_RUN, "there is no such run");
        }
    }

    private int scannerId(String name) {
        for (Device device : simulation.manifest().devices()) {
            if (SyntheticEvent.nameOf(device.id()).equals(name)) {
                return device.id();
            }
        }
        throw new SimulatorException(Code.INVALID_REQUEST, "there is no such perspective");
    }
}
