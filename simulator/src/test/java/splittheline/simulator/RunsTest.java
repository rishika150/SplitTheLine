package splittheline.simulator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.OperatingSystemMXBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;
import splittheline.simulator.Run.Mode;
import splittheline.simulator.SimulatorException.Code;
import splittheline.simulator.view.ActionView;
import splittheline.simulator.view.RunView;

/** Whose run it is, how many there may be, how long they live, and what is left of them. */
class RunsTest {
    private static final Duration IDLE = Duration.ofMinutes(20);

    @TempDir Path directory;

    private final TestClock clock = new TestClock();
    private final List<String> failures = new ArrayList<>();
    private Path storage;
    private Runs runs;

    @BeforeEach
    void open() throws Exception {
        storage = directory.resolve("storage");
        runs = open(new RunLimits(4, 2, 100, 300, IDLE, IDLE));
    }

    private Runs open(RunLimits limits) throws IOException {
        return new Runs(storage, limits, clock,
                (run, scanner, failure, cause) -> failures.add(failure));
    }

    @AfterEach
    void close() throws Exception {
        runs.close();
        assertEquals(List.of(), directories(), "nothing may be left on disk");
        assertEquals(List.of(), failures);
    }

    @Test
    void runsDoNotShareAnything() {
        Run mine = create("me");
        Run yours = create("you");
        scan(mine, 145);

        assertEquals("ADMITTED", scan(yours, 145), "another event, another ticket 145");
        assertEquals("ALREADY_ADMITTED", scan(mine, 145));
        assertEquals(1, yours.observer(null).totals().admitted());
        assertEquals(0, yours.observer(null).totals().rejected());
        assertNotEquals(mine.scanner("A", null, -1).journal(), yours.scanner("A", null, -1).journal());
    }

    @Test
    void aRunBelongsToItsSession() {
        String id = create("me").describe().id();

        for (Executable intrusion : List.<Executable>of(() -> runs.find("you", id),
                () -> runs.dispose("you", id), () -> runs.reset("you", id, null),
                () -> runs.branch("you", id, 0, null), () -> runs.replay("you", id))) {
            refused(Code.RUN_ACCESS_DENIED, intrusion);
        }
        assertEquals(1, runs.count());
        runs.find("me", id);
        refused(Code.UNKNOWN_RUN, () -> runs.find("me", "11111111-1111-1111-1111-111111111111"));
        refused(Code.UNKNOWN_RUN, () -> runs.find("me", "../../etc"));
    }

    @Test
    void anIdleRunExpires() throws Exception {
        Run used = create("me");
        String forgotten = create("me").describe().id();
        clock.advance(IDLE.minusSeconds(1));
        scan(runs.find("me", used.describe().id()), 1);
        assertEquals(0, runs.removeExpired());
        clock.advance(Duration.ofSeconds(1));

        assertEquals(1, runs.removeExpired());

        assertEquals(1, runs.count());
        assertEquals(1, directories().size());
        refused(Code.RUN_EXPIRED, () -> runs.find("me", forgotten));
        refused(Code.RUN_ACCESS_DENIED, () -> runs.find("you", forgotten));
        assertEquals("ACTIVE", runs.find("me", used.describe().id()).describe().status());
        assertEquals(clock.instant().plus(IDLE),
                runs.find("me", used.describe().id()).describe().expiresAt());
    }

    /** Nobody has cleaned up yet, and still an expired run cannot be used. */
    @Test
    void anExpiredRunIsGoneEvenBeforeItIsClearedAway() throws Exception {
        Run run = create("me");
        String id = run.describe().id();
        clock.advance(IDLE);

        refused(Code.RUN_EXPIRED, () -> runs.find("me", id));

        assertEquals(0, runs.count());
        assertEquals(List.of(), directories());
        refused(Code.UNKNOWN_RUN, () -> run.observer(null));
        refused(Code.RUN_EXPIRED, () -> runs.dispose("me", id));
    }

    @Test
    void aDisposedRunIsGone() throws Exception {
        Run run = create("me");
        String id = run.describe().id();
        assertEquals(1, directories().size());

        runs.dispose("me", id);

        assertEquals(List.of(), directories());
        refused(Code.UNKNOWN_RUN, () -> runs.find("me", id));
        refused(Code.WRONG_RUN_STATE, () -> run.execute("late", 1, action(145)));
        run.close();
    }

    /** The answer was lost, so the browser asks again. It must not end up with a run nobody knows of. */
    @Test
    void theSameRequestAgainGivesTheSameRun() {
        String story = runs.create("me", Mode.GUIDED, "request-1").id();
        assertEquals(story, runs.create("me", Mode.GUIDED, "request-1").id());
        runs.find("me", story).advance("command-1", 0);

        String copy = runs.branch("me", story, 3, "request-2").id();
        scan(runs.find("me", copy), 145);

        assertEquals(copy, runs.branch("me", story, 3, "request-2").id());
        assertEquals(4, runs.branch("me", story, 3, "request-2").step(), "it is where it is");
        assertEquals(2, runs.count());
        runs.dispose("me", story);
        assertEquals(copy, runs.branch("me", story, 3, "request-2").id(),
                "also if what it was copied from is gone");
    }

    @Test
    void aRepeatedResetGivesTheSameReplacement() {
        String old = create("me").describe().id();
        String fresh = runs.reset("me", old, "request-1").id();

        assertEquals(fresh, runs.reset("me", old, "request-1").id());

        assertEquals(1, runs.count());
        refused(Code.UNKNOWN_RUN, () -> runs.reset("me", old, "request-2"));
        assertEquals(1, runs.count());
    }

    /** The visitor starts the experiment again, and not the event. The story may be long gone by then. */
    @Test
    void aCopyGoesBackToWhereItWasMade() {
        String story = runs.create("me", Mode.GUIDED, null).id();
        runs.find("me", story).advance("command-1", 0);
        RunView copy = runs.branch("me", story, 3, null);
        assertEquals(new RunView.Origin(story, 3), copy.origin());
        scan(runs.find("me", copy.id()), 145);
        runs.dispose("me", story);

        RunView again = runs.reset("me", copy.id(), "request-1");

        assertEquals(3, again.step());
        assertEquals(copy.origin(), again.origin());
        assertEquals(again.id(), runs.reset("me", copy.id(), "request-1").id());
        Run run = runs.find("me", again.id());
        assertFalse(run.observer(null).scanners().get(0).connected(), "A was cut off by then");
        assertEquals("ADMITTED", scan(run, 145), "nothing of the last attempt is left");
        assertEquals(1, runs.count());
        assertEquals(3, runs.reset("me", again.id(), null).step(), "and again");
    }

    /** Going on from an earlier step makes another copy, and starting again still means from the start. */
    @Test
    void aCopyOfACopyBeganInTheSamePlace() {
        String story = runs.create("me", Mode.GUIDED, null).id();
        runs.find("me", story).advance("command-1", 0);
        String copy = runs.branch("me", story, 3, null).id();
        scan(runs.find("me", copy), 145);
        scan(runs.find("me", copy), 146);
        runs.dispose("me", story);

        RunView second = runs.branch("me", copy, 4, null);
        assertEquals(4, second.step());
        assertEquals(new RunView.Origin(story, 3), second.origin());
        RunView again = runs.reset("me", second.id(), null);
        assertEquals(3, again.step());
        runs.dispose("me", again.id());

        assertEquals(new RunView.Origin(copy, 2), runs.branch("me", copy, 2, null).origin(),
                "earlier than the copy itself");
    }

    @Test
    void aSessionCanListItsRuns() {
        String first = create("me").describe().id();
        clock.advance(IDLE.minusSeconds(1));
        String second = create("me").describe().id();
        create("you");

        assertEquals(List.of(first, second), runs.of("me").stream().map(RunView::id).toList());
        clock.advance(Duration.ofSeconds(1));
        assertEquals(List.of(second), runs.of("me").stream().map(RunView::id).toList(),
                "looking at the list keeps nothing alive");
        assertEquals(List.of(), runs.of("nobody"));
    }

    @Test
    void anIdForARequestMeansOneRequestOfOneSession() {
        String mine = runs.create("me", Mode.GUIDED, "request-1").id();

        refused(Code.COMMAND_ID_CONFLICT, () -> runs.create("me", Mode.SANDBOX, "request-1"));
        refused(Code.COMMAND_ID_CONFLICT, () -> runs.branch("me", mine, 0, "request-1"));
        refused(Code.COMMAND_ID_CONFLICT, () -> runs.reset("me", mine, "request-1"));
        assertNotEquals(mine, runs.create("you", Mode.GUIDED, "request-1").id());
        assertEquals(2, runs.count());
    }

    @Test
    void aRunThatIsGoneIsMadeAgain() {
        String first = runs.create("me", Mode.SANDBOX, "request-1").id();
        runs.dispose("me", first);
        String second = runs.create("me", Mode.SANDBOX, "request-1").id();
        assertNotEquals(first, second);
        clock.advance(IDLE);
        assertNotEquals(second, runs.create("me", Mode.SANDBOX, "request-1").id());
        assertEquals(1, runs.count());
    }

    /** Each of them could take the new run for its own surplus one, and remove it. */
    @Test
    void theSameResetManyTimesAtOnceReplacesOnce() throws Exception {
        runs.close();
        runs = open(new RunLimits(4, 3, 10_000, 300, IDLE, IDLE));
        String story = runs.create("me", Mode.GUIDED, null).id();
        runs.find("me", story).advance("command-1", 0);
        String current = runs.branch("me", story, 3, null).id();
        ExecutorService threads = Executors.newFixedThreadPool(6);
        try {
            for (int round = 0; round < 60; round++) {
                String old = current;
                String request = "request-" + round;
                CyclicBarrier together = new CyclicBarrier(6);
                List<Future<String>> answers = new ArrayList<>();
                for (int i = 0; i < 6; i++) {
                    answers.add(threads.submit(() -> {
                        together.await();
                        return runs.reset("me", old, request).id();
                    }));
                }
                List<String> ids = new ArrayList<>();
                for (Future<String> answer : answers) {
                    ids.add(answer.get());
                }
                assertEquals(1, ids.stream().distinct().count(), "round " + round);
                current = ids.get(0);
                assertEquals(3, runs.find("me", current).describe().step());
                assertEquals(2, runs.count(), "round " + round);
            }
        } finally {
            threads.shutdownNow();
        }
    }

    /** Neither a second click nor an impatient client that asks again may use up another place. */
    @Test
    void theSameRequestManyTimesAtOnceMakesOneRun() throws Exception {
        String story = runs.create("me", Mode.GUIDED, null).id();
        runs.find("me", story).advance("command-1", 0);
        ExecutorService threads = Executors.newFixedThreadPool(8);
        try {
            CyclicBarrier together = new CyclicBarrier(8);
            List<Future<String>> answers = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                answers.add(threads.submit(() -> {
                    together.await();
                    return runs.branch("me", story, 3, "request-1").id();
                }));
            }
            List<String> ids = new ArrayList<>();
            for (Future<String> answer : answers) {
                ids.add(answer.get());
            }
            assertEquals(1, ids.stream().distinct().count());
            assertEquals(2, runs.count());
        } finally {
            threads.shutdownNow();
        }
    }

    @Test
    void aResetGivesANewRunOfTheSameKind() throws Exception {
        create("me");
        Run old = create("me");
        scan(old, 145);

        RunView fresh = runs.reset("me", old.describe().id(), null);

        assertNotEquals(old.describe().id(), fresh.id());
        assertEquals("SANDBOX", fresh.mode());
        assertEquals("ADMITTED", scan(runs.find("me", fresh.id()), 145));
        assertEquals(2, runs.count());
        assertEquals(2, directories().size());
        refused(Code.UNKNOWN_RUN, () -> runs.find("me", old.describe().id()));
    }

    @Test
    void thereAreOnlySoManyRuns() {
        String first = create("me").describe().id();
        create("me");
        assertEquals("TOO_MANY_RUNS_IN_SESSION",
                refused(Code.LIMIT_REACHED, () -> create("me")).reason());
        assertTrue(runs.replay("me", first).equivalent(), "looking at a run again needs no room");
        create("you");
        create("them");

        assertEquals("TOO_MANY_RUNS", refused(Code.LIMIT_REACHED, () -> create("us")).reason());

        clock.advance(IDLE);
        runs.removeExpired();
        create("us");
    }

    /** A program that makes runs and leaves them must not keep everybody out for the whole idle time. */
    @Test
    void aRunThatNobodyUsesMakesRoomOnceEverythingIsTaken() throws Exception {
        runs.close();
        runs = open(new RunLimits(3, 2, 100, 300, IDLE, Duration.ofMinutes(2)));
        String oldest = create("one").describe().id();
        clock.advance(Duration.ofSeconds(1));
        String abandoned = create("two").describe().id();
        clock.advance(Duration.ofSeconds(1));
        String other = create("three").describe().id();
        clock.advance(Duration.ofSeconds(117));
        assertEquals("TOO_MANY_RUNS", refused(Code.LIMIT_REACHED, () -> create("me")).reason());
        runs.find("one", oldest);

        clock.advance(Duration.ofSeconds(2));
        create("me");

        assertEquals(oldest, runs.find("one", oldest).describe().id(), "it is in use");
        assertEquals(other, runs.find("three", other).describe().id(), "it is a little newer");
        refused(Code.RUN_EXPIRED, () -> runs.find("two", abandoned));
        assertEquals(3, runs.count());
        assertEquals("TOO_MANY_RUNS", refused(Code.LIMIT_REACHED, () -> create("us")).reason());
    }

    @Test
    void itSaysWhetherItsStorageWorks() throws Exception {
        assertTrue(runs.isWorking());
        assertEquals(List.of(), directories(), "the check clears up after itself");
    }

    /** Dropping the cookie must not be a way around the limits. */
    @Test
    void thereAreOnlySoManyNewRunsAMinute() throws Exception {
        runs.close();
        runs = open(new RunLimits(4, 2, 3, 300, IDLE, IDLE));
        for (int i = 0; i < 3; i++) {
            runs.dispose("visitor" + i, create("visitor" + i).describe().id());
        }
        refused(Code.LIMIT_REACHED, () -> create("visitor3"));
        clock.advance(Duration.ofSeconds(59));
        refused(Code.LIMIT_REACHED, () -> create("visitor3"));
        clock.advance(Duration.ofSeconds(1));
        create("visitor3");
    }

    /** Every way to a new simulation counts as one, and a refusal costs nothing. */
    @Test
    void resettingBranchingAndReplayingCountAsNewRuns() throws Exception {
        runs.close();
        runs = open(new RunLimits(4, 3, 4, 300, IDLE, IDLE));
        String first = create("me").describe().id();
        String branch = runs.branch("me", first, 1, null).id();
        runs.replay("me", first);
        String fresh = runs.reset("me", first, null).id();

        for (Executable another : List.<Executable>of(() -> create("you"),
                () -> runs.branch("me", fresh, 1, null), () -> runs.replay("me", fresh),
                () -> runs.reset("me", fresh, null))) {
            assertEquals("TOO_MANY_RUNS", refused(Code.LIMIT_REACHED, another).reason());
        }
        assertEquals(2, runs.count());
        runs.find("me", branch);
        runs.find("me", fresh);
    }

    @Test
    void aBranchNeedsAPlaceOfItsOwn() {
        create("me");
        Run second = create("me");

        assertEquals("TOO_MANY_RUNS_IN_SESSION", refused(Code.LIMIT_REACHED,
                () -> runs.branch("me", second.describe().id(), 1, null)).reason());

        runs.reset("me", second.describe().id(), null);
        assertEquals(2, runs.count(), "a reset only replaces");
    }

    /** A branch starts with the steps it has copied, so it is no way around the step limit. */
    @Test
    void aBranchBringsItsStepsWithIt() throws Exception {
        runs.close();
        runs = open(new RunLimits(4, 2, 100, 3, IDLE, IDLE));
        Run run = create("me");
        scan(run, 1);
        scan(run, 2);

        Run branch = runs.find("me", runs.branch("me", run.describe().id(), 3, null).id());

        assertEquals(3, branch.describe().step());
        refused(Code.LIMIT_REACHED, () -> scan(branch, 3));
    }

    /** An impatient visitor presses the button twice. That must not leave a run nobody knows of. */
    @Test
    void simultaneousResetsLeaveOneRun() throws Exception {
        runs.close();
        runs = open(new RunLimits(10, 5, 1_000, 300, IDLE, IDLE));
        ExecutorService threads = Executors.newFixedThreadPool(3);
        try {
            for (int round = 0; round < 15; round++) {
                String old = create("me").describe().id();
                CyclicBarrier barrier = new CyclicBarrier(3);
                Callable<String> reset = () -> {
                    barrier.await();
                    try {
                        return runs.reset("me", old, null).id();
                    } catch (SimulatorException e) {
                        return e.code().name();
                    }
                };
                List<String> answers = new ArrayList<>();
                for (Future<String> answer : threads.invokeAll(List.of(reset, reset, reset))) {
                    answers.add(answer.get());
                }
                assertEquals(2, answers.stream().filter("UNKNOWN_RUN"::equals).count(),
                        answers.toString());
                assertEquals(1, runs.count());
                assertEquals(1, directories().size());
                runs.dispose("me", answers.stream().filter(answer ->
                        !answer.equals("UNKNOWN_RUN")).findFirst().orElseThrow());
            }
        } finally {
            threads.shutdownNow();
        }
    }

    @Test
    void manyVisitorsAtOnceStayWithinTheLimits() throws Exception {
        ExecutorService threads = Executors.newFixedThreadPool(12);
        try {
            List<Callable<String>> visitors = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                String owner = "visitor" + i;
                visitors.add(() -> {
                    try {
                        return scan(create(owner), 145);
                    } catch (SimulatorException e) {
                        return e.code().name();
                    }
                });
            }
            List<String> answers = new ArrayList<>();
            for (Future<String> answer : threads.invokeAll(visitors)) {
                answers.add(answer.get());
            }
            assertEquals(4, answers.stream().filter("ADMITTED"::equals).count(), answers.toString());
            assertEquals(8, answers.stream().filter("LIMIT_REACHED"::equals).count());
        } finally {
            threads.shutdownNow();
        }
        assertEquals(4, runs.count());
        assertEquals(4, directories().size());
    }

    /** Open files are counted by the operating system, so a forgotten connection would show. */
    @Test
    void repeatedUseLeavesNoFilesAndNoConnections() throws Exception {
        cycle(3);
        long before = openFiles();
        cycle(30);
        long after = openFiles();

        assertTrue(after <= before + 3, "open files went from " + before + " to " + after);
        assertEquals(List.of(), directories());
        assertEquals(0, runs.count());
        System.out.println("evidence: 30 runs created, used and disposed, open files "
                + before + " before and " + after + " after");
    }

    private void cycle(int times) {
        for (int i = 0; i < times; i++) {
            clock.advance(Duration.ofMinutes(1));
            Run run = create("me");
            scan(run, 145);
            run.execute("restart", 2, new ActionView(
                    "RESTART", "A", null, null, null, null, null, null));
            assertTrue(runs.replay("me", run.describe().id()).equivalent());
            runs.dispose("me", run.describe().id());
        }
    }

    private static long openFiles() {
        OperatingSystemMXBean system = ManagementFactory.getOperatingSystemMXBean();
        return system instanceof com.sun.management.UnixOperatingSystemMXBean unix
                ? unix.getOpenFileDescriptorCount() : 0;
    }

    @Test
    void shuttingDownEndsEveryRun() throws Exception {
        Run run = create("me");
        create("you");

        runs.close();

        assertEquals(List.of(), directories());
        refused(Code.UNKNOWN_RUN, () -> run.observer(null));
        refused(Code.WRONG_RUN_STATE, () -> create("me"));
    }

    @Test
    void leftoversOfAKilledProcessAreClearedAway() throws Exception {
        runs.close();
        Path leftover = Files.createDirectory(storage.resolve("run-left"));
        Files.writeString(leftover.resolve("scanner-1.db"), "old");
        Path other = Files.createDirectory(storage.resolve("something-else"));

        runs = open(RunLimits.publicDemonstration());

        assertFalse(Files.exists(leftover));
        assertTrue(Files.exists(other), "only what belongs to runs is deleted");
        Files.delete(other);
    }

    @Test
    void storageIsForOneProcessAtATime() {
        assertThrows(IOException.class, () -> open(RunLimits.publicDemonstration()));
        create("me");
    }

    private Run create(String owner) {
        return runs.find(owner, runs.create(owner, Mode.SANDBOX, null).id());
    }

    private static String scan(Run run, long ticket) {
        int step = run.describe().step();
        return run.execute("scan-" + step, step, action(ticket)).events().get(0).outcome();
    }

    private static ActionView action(long ticket) {
        return new ActionView("SCAN", "A", ticket, null, null, null, null, null);
    }

    private List<Path> directories() throws IOException {
        try (Stream<Path> children = Files.list(storage)) {
            return children.filter(Files::isDirectory).toList();
        }
    }

    private static SimulatorException refused(Code code, Executable action) {
        SimulatorException refusal = assertThrows(SimulatorException.class, action);
        assertEquals(code, refusal.code(), refusal.getMessage());
        return refusal;
    }
}
