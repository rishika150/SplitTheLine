package splittheline.simulator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;
import splittheline.core.scanner.ScannerStore;
import splittheline.core.scanner.StoreException;
import splittheline.simulator.Run.Mode;
import splittheline.simulator.SimulatorException.Code;
import splittheline.simulator.view.ActionView;
import splittheline.simulator.view.ActionsView;
import splittheline.simulator.view.CommandView;
import splittheline.simulator.view.ObserverView;
import splittheline.simulator.view.ObserverView.Expectation;
import splittheline.simulator.view.ReplayView;
import splittheline.simulator.view.RunView;
import splittheline.simulator.view.ScannerView;
import splittheline.simulator.view.StepView;

/** Commands, the guided story, history and repetition, through what the server uses. */
class RunTest {
    private static final String ME = "me";

    @TempDir Path directory;

    private final TestClock clock = new TestClock();
    private final List<String> failures = new ArrayList<>();
    private Runs runs;
    private int commands;

    @BeforeEach
    void open() throws Exception {
        runs = new Runs(directory.resolve("runs"),
                new RunLimits(20, 20, 1_000, 40, Duration.ofMinutes(20),
                        Duration.ofMinutes(2)), clock,
                (run, scanner, failure, cause) -> failures.add(failure));
    }

    @AfterEach
    void close() throws Exception {
        runs.close();
    }

    @Test
    void theGuidedStoryIsPlayedByRealScanners() {
        Run run = start(Mode.GUIDED);
        List<String> milestones = new ArrayList<>();
        for (int number = 1; number <= 9; number++) {
            RunView after = advance(run).run();
            assertEquals(number, after.milestone());
            ObserverView.Milestone milestone =
                    run.observer(null).guide().milestones().get(number - 1);
            assertEquals(after.step(), milestone.step());
            assertFalse(milestone.results().isEmpty());
            assertTrue(milestone.results().stream().allMatch(Expectation::met),
                    milestone.results().toString());
            assertEquals(number == 5, milestone.decision());
            assertEquals("VERIFIED", run.observer(null).monitor().status());
            milestones.add(milestone.name());
        }
        assertEquals(List.of("Offline", "First scan", "In transit", "Delivered", "Receipt lost",
                "Copy refused", "Retry", "Confirmed", "Synced"), milestones);
        assertEquals("COMPLETED", run.describe().status());

        ObserverView end = run.observer(null);
        assertEquals(new ObserverView.Totals(2, 0, 4, 0, 1), end.totals());
        assertEquals("COMPLETED", end.guide().status());
        assertTrue(end.server().coverage().complete());
        assertEquals(List.of(145L, 146L), end.groups().get(1).admittedTickets());
        refused(Code.WRONG_RUN_STATE, () -> advance(run));
    }

    /** At every milestone, also in between its commands, nobody shares Blue 02. */
    @Test
    void theGuidedStoryHasAnIntervalWithoutAHolder() {
        Run run = finished();
        List<String> holders = new ArrayList<>();
        for (int step = 0; step <= run.describe().step(); step++) {
            String holder = run.observer(step).groups().get(1).holder();
            if (holders.isEmpty() || !String.valueOf(holder).equals(holders.get(holders.size() - 1))) {
                holders.add(String.valueOf(holder));
            }
            assertEquals("A", run.observer(step).groups().get(0).holder(), "Blue 01 stays");
        }
        assertEquals(List.of("A", "null", "E"), holders);
    }

    /** Somebody has already used ticket 145, so the story cannot go as planned. It has to say so. */
    @Test
    void aStoryThatGoesWrongIsShownAsItWas() {
        Run run = start(Mode.GUIDED);
        advance(run);
        run.repeat(List.of(new Action.Scan("A", 145)));

        CommandView failed = advance(run);

        assertEquals("SCENARIO_FAILED", failed.run().status());
        ObserverView view = run.observer(null);
        assertEquals("FAILED", view.guide().status());
        List<Expectation> results = view.guide().milestones().get(1).results();
        assertEquals(List.of(new Expectation("answer of A to ticket 145", "ADMITTED",
                "ALREADY_ADMITTED", false)), results);
        assertEquals(1, view.totals().admitted());
        assertNull(view.guide().milestones().get(2).step());
        refused(Code.WRONG_RUN_STATE, () -> advance(run));
    }

    @Test
    void anActionThatBecameImpossibleAlsoFailsTheStory() {
        Run run = start(Mode.GUIDED);
        advance(run);
        run.repeat(List.of(new Action.PowerOff("E")));

        assertEquals("SCENARIO_FAILED", advance(run).run().status());

        List<Expectation> results = run.observer(null).guide().milestones().get(1).results();
        assertEquals(new Expectation("SCAN is possible", "true", "SCANNER_OFF", false),
                results.get(results.size() - 1));
    }

    @Test
    void aRepeatedCommandIsAnsweredAndNotRepeated() {
        Run run = start(Mode.SANDBOX);
        CommandView first = run.execute("scan-145", 1, scan("A", 145));
        run.execute("scan-146", 2, scan("A", 146));

        CommandView again = run.execute("scan-145", 1, scan("A", 145));

        assertSame(first, again);
        assertEquals(3, run.describe().step());
        assertEquals(0, run.observer(null).totals().rejected());
    }

    @Test
    void aCommandIdStandsForOneCommand() {
        Run run = start(Mode.SANDBOX);
        run.execute("one", 1, scan("A", 145));

        refused(Code.COMMAND_ID_CONFLICT, () -> run.execute("one", 1, scan("A", 146)));
        refused(Code.COMMAND_ID_CONFLICT, () -> run.execute("one", 2, scan("A", 145)));
        assertEquals(2, run.describe().step());
    }

    @Test
    void aCommandForAnotherStepIsStale() {
        Run run = start(Mode.SANDBOX);
        for (int wrong : new int[] {0, 2, -1}) {
            refused(Code.STALE_COMMAND, () -> run.execute("x" + wrong, wrong, scan("A", 145)));
        }
        assertEquals(1, run.describe().step());
        // A refused command has used up neither its ID nor a step.
        run.execute("x0", 1, scan("A", 145));
        assertEquals(2, run.describe().step());
    }

    /** A scanner's refusal is a result. An impossible action is not a command at all. */
    @Test
    void refusalsAndObstaclesAreDifferentThings() {
        Run run = start(Mode.SANDBOX);
        CommandView refusal = run.execute("a", 1, scan("B", 145));
        assertEquals("WRONG_GROUP", refusal.events().get(0).outcome());
        assertEquals(2, refusal.run().step());

        SimulatorException obstacle = refused(Code.ACTION_NOT_POSSIBLE,
                () -> run.execute("b", 2, action("POWER_ON", "A")));
        assertEquals("SCANNER_RUNNING", obstacle.reason());
        assertEquals(2, run.describe().step());
    }

    @Test
    void actionsNeedTheirOwnFieldsAndNoOthers() {
        Run run = start(Mode.SANDBOX);
        refused(Code.INVALID_REQUEST, () -> run.execute("a", 1, null));
        refused(Code.INVALID_REQUEST, () -> run.execute("a", 1, action(null, "A")));
        refused(Code.INVALID_REQUEST, () -> run.execute("a", 1, action("SCAN", "A")));
        refused(Code.INVALID_REQUEST, () -> run.execute("a", 1,
                new ActionView("RESTART", "A", 145L, null, null, null, null, null)));
        for (String type : List.of("OPEN_EVENT", "DELETE_DATABASE", "scan", "")) {
            refused(Code.UNSUPPORTED_OPERATION, () -> run.execute("a", 1, action(type, "A")));
        }
        assertEquals(1, run.describe().step());
    }

    @Test
    void eachKindOfRunTakesItsOwnCommands() {
        Run guided = start(Mode.GUIDED);
        Run sandbox = start(Mode.SANDBOX);
        refused(Code.WRONG_RUN_STATE, () -> guided.execute("a", 0, scan("A", 145)));
        refused(Code.WRONG_RUN_STATE, () -> sandbox.advance("a", 1));
        assertFalse(guided.actions().accepted());
        assertTrue(sandbox.actions().accepted());
        assertNull(sandbox.observer(null).guide());
    }

    /** Ten tabs send different commands for the same step. One wins, and the others learn why. */
    @Test
    void concurrentCommandsHaveOneWinner() throws Exception {
        Run run = start(Mode.SANDBOX);
        ExecutorService threads = Executors.newFixedThreadPool(10);
        try {
            for (int round = 0; round < 15; round++) {
                int step = run.describe().step();
                CyclicBarrier barrier = new CyclicBarrier(10);
                List<Callable<String>> tabs = new ArrayList<>();
                for (int tab = 0; tab < 10; tab++) {
                    String command = "r" + round + "t" + tab;
                    long ticket = 1 + 10L * round + tab;
                    tabs.add(() -> {
                        barrier.await();
                        try {
                            return run.execute(command, step, scan("A", ticket))
                                    .events().get(0).outcome();
                        } catch (SimulatorException e) {
                            return e.code().name();
                        }
                    });
                }
                List<String> answers = new ArrayList<>();
                for (Future<String> answer : threads.invokeAll(tabs)) {
                    answers.add(answer.get());
                }
                assertEquals(1, answers.stream().filter("ADMITTED"::equals).count(),
                        answers.toString());
                assertEquals(9, answers.stream().filter("STALE_COMMAND"::equals).count());
                assertEquals(step + 1, run.describe().step());
            }
        } finally {
            threads.shutdownNow();
        }
        assertEquals(15, run.observer(null).totals().admitted());
    }

    /** One command is sent ten times at once, as an impatient browser might. */
    @Test
    void concurrentRepetitionsHaveOneEffect() throws Exception {
        Run run = start(Mode.SANDBOX);
        ExecutorService threads = Executors.newFixedThreadPool(10);
        try {
            CyclicBarrier barrier = new CyclicBarrier(10);
            Callable<CommandView> send = () -> {
                barrier.await();
                return run.execute("same", 1, scan("A", 145));
            };
            Set<CommandView> answers = new HashSet<>();
            for (Future<CommandView> answer : threads.invokeAll(
                    Collections.nCopies(10, send))) {
                answers.add(answer.get());
            }
            assertEquals(1, answers.size());
        } finally {
            threads.shutdownNow();
        }
        assertEquals(2, run.describe().step());
        assertEquals(1, run.observer(null).totals().admitted());
    }

    @Test
    void lookingBackChangesNothing() {
        Run run = finished();
        ObserverView end = run.observer(null);
        ScannerView a = run.scanner("A", null, -1);
        List<Object> past = new ArrayList<>();
        for (int pass = 0; pass < 2; pass++) {
            List<Object> views = new ArrayList<>();
            for (int step = end.step(); step >= 0; step--) {
                assertEquals(step, run.observer(step).step());
                views.add(run.observer(step));
                views.add(run.scanner("A", step, -1));
                views.add(run.scanner("E", step, -1));
                views.add(run.server(step, -1));
            }
            assertTrue(past.isEmpty() || past.equals(views), "the past stays as it was");
            past = views;
        }
        assertEquals(end, run.observer(null));
        assertEquals(a, run.scanner("A", null, -1));
        // Before the first scan, no view can know of ticket 145 or anything later.
        assertFalse(run.observer(3).toString().contains("admittedTickets=[145"));
        assertEquals("READY", run.scanner("A", 0, -1).phase());
        assertEquals(1, run.scanner("A", 0, -1).journal().size());
        refused(Code.INVALID_REQUEST, () -> run.observer(end.step() + 1));
        refused(Code.INVALID_REQUEST, () -> run.observer(-1));
    }

    @Test
    void eachStepSaysWhatItChanged() {
        Run run = finished();
        List<StepView> steps = run.steps();

        assertEquals(run.describe().step(), steps.size());
        StepView commit = steps.stream().filter(step ->
                step.action().type().equals("COMMIT_TRANSFER")).findFirst().orElseThrow();
        assertEquals(3, commit.milestone());
        assertEquals(List.of(new StepView.Change(
                "A", "Blue 02", "ACTIVE", "SENT_UNCONFIRMED", 1, 1)), commit.changes());
        StepView delivery = steps.get(commit.step());
        assertEquals(List.of(new StepView.Change(
                "E", "Blue 02", "REQUESTED", "ACTIVE", 0, 1)), delivery.changes());
        assertEquals(List.of(1, 1, 1, 2, 2, 2, 3, 3, 4, 5, 6, 7, 7, 7, 7, 7, 8),
                steps.subList(0, 17).stream().map(StepView::milestone).toList());
    }

    @Test
    void theSameActionsAlwaysMeanTheSame() {
        Run guided = finished();
        ReplayView replay = runs.replay(ME, guided.describe().id());
        assertEquals(new ReplayView(true, 31, 52, List.of()), replay);

        Run sandbox = start(Mode.SANDBOX);
        act(sandbox, new ActionView("REQUEST_TRANSFER", "E", null, "Blue 02", "A", null, null, null));
        act(sandbox, message("DELIVER", "m1"));
        act(sandbox, new ActionView("COMMIT_TRANSFER", "A", null, null, null, "m1", null, null));
        act(sandbox, new ActionView("DELAY", null, null, null, null, "m2", null, 2));
        act(sandbox, action("RESTART", "A"));
        act(sandbox, action("POWER_OFF", "B"));
        act(sandbox, action("LOSE", "C"));
        act(sandbox, scan("E", 146));
        assertTrue(runs.replay(ME, sandbox.describe().id()).equivalent());
        assertEquals("ADMITTED",
                sandbox.observerTrace(null, 0).events().getLast().outcome());
        assertEquals(2, runs.count(), "a repetition does not stay");
    }

    /** Five visitors play the story. Nothing random may show in the result. */
    @Test
    void everyGuidedRunEndsTheSame() {
        List<String> first = finished().semanticRecord();
        for (int i = 0; i < 4; i++) {
            assertEquals(first, finished().semanticRecord());
        }
    }

    @Test
    void differencesBetweenRunsAreNoticed() {
        Run one = start(Mode.SANDBOX);
        Run two = start(Mode.SANDBOX);
        act(one, scan("A", 145));
        act(two, scan("A", 146));

        ReplayView comparison =
                SemanticRecord.compare(one.semanticRecord(), two.semanticRecord());

        assertFalse(comparison.equivalent());
        assertTrue(comparison.differences().get(0).contains("145"));
    }

    @Test
    void aBranchIsANewRunWithTheSamePast() {
        Run guided = finished();
        int lost = guided.observer(null).guide().milestones().get(4).step();
        List<String> before = guided.semanticRecord();

        RunView branch = runs.branch(ME, guided.describe().id(), lost, null);

        Run own = runs.find(ME, branch.id());
        assertEquals("SANDBOX", branch.mode());
        assertEquals(lost, branch.step());
        assertEquals(guided.scanner("A", lost, -1).groups(), own.scanner("A", null, -1).groups());
        assertNotEquals(guided.scanner("A", lost, -1).journal(), own.scanner("A", null, -1).journal(),
                "it has keys of its own");
        act(own, scan("A", 146));
        assertEquals("TRANSFER_PENDING", own.observer(null).rejected().getLast().outcome());
        assertEquals(before, guided.semanticRecord());
        assertEquals(1, runs.find(ME, runs.branch(ME, guided.describe().id(), 0, null).id())
                .describe().step(), "a branch from the start opens the event");
    }

    @Test
    void aRunEndsAtItsStepLimit() {
        Run run = start(Mode.SANDBOX);
        while (run.describe().step() < 40) {
            act(run, scan("A", 1));
        }
        refused(Code.LIMIT_REACHED, () -> act(run, scan("A", 2)));
        assertFalse(run.actions().accepted());
        assertEquals(40, run.observer(null).step(), "it can still be looked at");
        assertTrue(RunLimits.publicDemonstration().steps() >= 31, "the story fits");
        assertEquals(300, RunLimits.publicDemonstration().steps());
        assertEquals(Duration.ofMinutes(20), RunLimits.publicDemonstration().idle());
        assertEquals(1_000, SyntheticEvent.TICKETS);
        assertEquals(6, SyntheticEvent.SCANNERS + SyntheticEvent.SPARES);
    }

    @Test
    void possibleActionsAreListedWithTheirObstacles() {
        Run run = start(Mode.SANDBOX);
        act(run, new ActionView("REQUEST_TRANSFER", "E", null, "Blue 02", "A", null, null, null));
        act(run, action("POWER_OFF", "B"));

        ActionsView actions = run.actions();

        assertEquals(1_000, actions.choices().lastTicket());
        assertEquals(8, actions.choices().groups().size());
        assertEquals("SCANNER_OFF", option(actions, "SCAN", "B").obstacle());
        assertTrue(option(actions, "SCAN", "A").possible());
        assertTrue(option(actions, "POWER_ON", "B").possible());
        assertEquals("SCANNER_RUNNING", option(actions, "POWER_ON", "A").obstacle());
        assertEquals("REQUEST_NOT_READ", option(actions, "COMMIT_TRANSFER", "A").obstacle());
        // Whatever is listed as possible can be done, and whatever is not cannot.
        for (ActionsView.Option option : actions.options()) {
            ActionView view = option.action();
            if (view.type().equals("SCAN") || view.type().equals("REQUEST_TRANSFER")
                    || view.type().equals("LOSE")) {
                continue;
            }
            Run copy = runs.find(ME, runs.branch(ME, run.describe().id(), 3, null).id());
            if (option.possible()) {
                act(copy, view);
            } else {
                assertEquals(option.obstacle(), refused(Code.ACTION_NOT_POSSIBLE,
                        () -> act(copy, view)).reason());
            }
            runs.dispose(ME, copy.describe().id());
        }
    }

    /** The database disappears under a running scanner, which no command could ever do. */
    @Test
    void aBrokenSimulationStopsAndSaysSo() throws Exception {
        Run run = start(Mode.SANDBOX);
        act(run, scan("A", 145));
        Run broken = new Run("broken", Mode.SANDBOX, null, RunLimits.publicDemonstration(), clock,
                (id, scanner, failure, cause) -> failures.add(failure), brokenSimulation());

        refused(Code.INTERNAL_FAILURE, () -> broken.execute("a", 0, scan("A", 145)));

        assertEquals("BROKEN", broken.describe().status());
        assertTrue(failures.contains("BROKEN"));
        refused(Code.WRONG_RUN_STATE, () -> broken.execute("b", 0, scan("A", 145)));
        assertEquals(0, broken.observer(null).step(), "the past can still be looked at");
        broken.close();
    }

    private Simulation brokenSimulation() throws Exception {
        boolean[] armed = new boolean[1];
        Simulation simulation = new Simulation("broken",
                Files.createDirectory(directory.resolve("broken")),
                (id, scanner, failure, cause) -> { }, Map.of("A", store ->
                        new ScannerStore() {
                            @Override
                            public <T> T write(Work<T> work)
                                    throws StoreException {
                                return store.write(work);
                            }

                            @Override
                            public <T> T read(Work<T> work)
                                    throws StoreException {
                                if (armed[0]) {
                                    throw new StoreException("gone");
                                }
                                return store.read(work);
                            }
                        }));
        armed[0] = true;
        return simulation;
    }

    private Run start(Mode mode) {
        return runs.find(ME, runs.create(ME, mode, null).id());
    }

    private Run finished() {
        Run run = start(Mode.GUIDED);
        while (run.describe().status().equals("ACTIVE")) {
            advance(run);
        }
        assertEquals("COMPLETED", run.describe().status());
        return run;
    }

    private CommandView advance(Run run) {
        return run.advance("command-" + ++commands, run.describe().step());
    }

    private CommandView act(Run run, ActionView action) {
        return run.execute("command-" + ++commands, run.describe().step(), action);
    }

    private static ActionView scan(String scanner, long ticket) {
        return new ActionView("SCAN", scanner, ticket, null, null, null, null, null);
    }

    private static ActionView action(String type, String scanner) {
        return new ActionView(type, scanner, null, null, null, null, null, null);
    }

    private static ActionView message(String type, String message) {
        return new ActionView(type, null, null, null, null, message, null, null);
    }

    private static ActionsView.Option option(ActionsView actions, String type, String scanner) {
        return actions.options().stream().filter(option -> option.action().type().equals(type)
                && scanner.equals(option.action().scanner())).findFirst().orElseThrow();
    }

    private static SimulatorException refused(
            Code code, Executable action) {
        SimulatorException refusal = assertThrows(SimulatorException.class, action);
        assertEquals(code, refusal.code(), refusal.getMessage());
        return refusal;
    }
}
