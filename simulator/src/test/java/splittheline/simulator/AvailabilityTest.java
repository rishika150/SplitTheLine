package splittheline.simulator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static splittheline.simulator.World.BLUE_01;
import static splittheline.simulator.World.BLUE_02;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import splittheline.simulator.view.ObserverView;

/**
 * Whether a group is said to have stopped for good exactly if it has. What is said is compared with what
 * the engines do when everything that could still help has been tried.
 */
class AvailabilityTest {
    private static final List<String> SCANNERS = List.of("A", "B", "C", "D", "E", "F");

    @TempDir Path directory;

    /**
     * One failure at each of the six points of a handover from A to E, and again of the one after that,
     * from E to F. The second one is no different, except that nobody is left to take a lost spare's place.
     */
    @ParameterizedTest(name = "{1} {2} at point {0}")
    @CsvSource({
        "0, RESTART, A, AVAILABLE,", "0, RESTART, E, AVAILABLE,",
        "0, POWER_OFF, A, PAUSED, HOLDER_OFF", "0, LOSE, A, STOPPED, HOLDER_LOST",
        "0, LOSE, E, AVAILABLE,",
        "1, RESTART, A, AVAILABLE,", "1, RESTART, E, AVAILABLE,",
        "1, POWER_OFF, A, PAUSED, HOLDER_OFF", "1, LOSE, A, STOPPED, HOLDER_LOST",
        "1, LOSE, E, AVAILABLE,",
        "2, RESTART, A, AVAILABLE,", "2, RESTART, E, AVAILABLE,",
        "2, POWER_OFF, A, PAUSED, HOLDER_OFF", "2, LOSE, A, STOPPED, HOLDER_LOST",
        "2, LOSE, E, AVAILABLE,",
        "3, RESTART, A, PAUSED, GRANT_ON_ITS_WAY", "3, RESTART, E, PAUSED, GRANT_ON_ITS_WAY",
        "3, POWER_OFF, A, PAUSED, SENDER_OFF", "3, LOSE, A, STOPPED, GRANT_LOST",
        "3, LOSE, E, STOPPED, RECIPIENT_LOST",
        "4, RESTART, A, AVAILABLE,", "4, RESTART, E, AVAILABLE,",
        "4, POWER_OFF, A, AVAILABLE,", "4, LOSE, A, AVAILABLE,",
        "4, LOSE, E, STOPPED, HOLDER_LOST",
        "5, RESTART, A, AVAILABLE,", "5, RESTART, E, AVAILABLE,",
        "5, POWER_OFF, A, AVAILABLE,", "5, LOSE, A, AVAILABLE,",
        "5, LOSE, E, STOPPED, HOLDER_LOST"
    })
    void oneFailureDuringAHandover(
            int point, String failure, String scanner, String state, String cause)
            throws Exception {
        for (List<String> pair : List.of(List.of("A", "E"), List.of("E", "F"))) {
            fails(pair.get(0), pair.get(1), point, failure,
                    scanner.equals("A") ? pair.get(0) : pair.get(1), state, cause);
        }
    }

    private void fails(String from, String to, int point, String failure, String scanner,
            String state, String cause) throws Exception {
        try (World world = new World(directory)) {
            world.scan("A", 145);
            if (from.equals("E")) {
                world.handOver(BLUE_02, "A", "E");
            }
            handOverUpTo(world, point, from, to);
            world.perform(switch (failure) {
                case "RESTART" -> new Action.Restart(scanner);
                case "POWER_OFF" -> new Action.PowerOff(scanner);
                default -> new Action.Lose(scanner);
            });

            ObserverView view = world.observer();
            assertEquals(state, group(view, BLUE_02).availability());
            assertEquals(cause, group(view, BLUE_02).cause());
            assertEquals("NO_VIOLATION_SEEN", view.assessment().safety());
            assertEquals(state.equals("STOPPED"), view.assessment().stopped().contains(BLUE_02));
            assertEquals(failure.equals("RESTART") ? "COMPLETE" : "INCOMPLETE",
                    view.assessment().evidence());

            assertEquals(!state.equals("STOPPED"), canBeAdmittedAfterAll(world, 146));
            assertEquals(0, world.observer().totals().duplicateAdmissions());
            assertEquals("NO_VIOLATION_SEEN", world.observer().assessment().safety());
        }
    }

    @Test
    void whatIsKeptApart() throws Exception {
        try (World world = new World(directory)) {
            world.export(BLUE_02, "A", "E");
            world.perform(new Action.Lose("E"));
            world.perform(new Action.PowerOff("B"));

            ObserverView view = world.observer();

            assertEquals("VERIFIED", view.monitor().checks().get(3).status());
            assertEquals(new ObserverView.Assessment("NO_VIOLATION_SEEN", List.of(),
                    List.of(BLUE_02), List.of("Blue 03", "Blue 04"), "INCOMPLETE", List.of(
                            new ObserverView.Unseen("B", false, List.of("Blue 03", "Blue 04")),
                            new ObserverView.Unseen("E", true, List.of()))), view.assessment());
            assertEquals("AVAILABLE", group(view, BLUE_01).availability(),
                    "A's other group has nothing to do with it");
        }
    }

    /** Somebody else has read the code, so a picture of it may exist. */
    @Test
    void aCopyOfTheGrantIsEnough() throws Exception {
        try (World world = new World(directory)) {
            String grant = world.export(BLUE_02, "A", "E");
            world.deliver(grant, "F");
            world.perform(new Action.Lose("A"));

            assertEquals("PAUSED", group(world.observer(), BLUE_02).availability());
            assertEquals("GRANT_ON_ITS_WAY", group(world.observer(), BLUE_02).cause());
            assertEquals(true, canBeAdmittedAfterAll(world, 146));
        }
    }

    @Test
    void movesAreCountedDown() throws Exception {
        try (World world = new World(directory)) {
            assertEquals(2, group(world.observer(), BLUE_02).movesLeft());
            world.handOver(BLUE_02, "A", "E");
            assertEquals(1, group(world.observer(), BLUE_02).movesLeft());
            world.handOver(BLUE_02, "E", "F");
            assertEquals(0, group(world.observer(), BLUE_02).movesLeft());
            assertNull(group(world.observer(), BLUE_02).cause());
            world.perform(new Action.Close("F"));
            assertEquals("CLOSED", group(world.observer(), BLUE_02).availability());
        }
    }

    /** Whatever happens, a group that has stopped for good stays so, and every other one can go on. */
    @Test
    void nothingBringsAStoppedGroupBack() throws Exception {
        int found = 0;
        for (int seed = 1; seed <= 25; seed++) {
            Random random = new Random(seed);
            try (World world = new World(directory)) {
                List<String> stopped = new ArrayList<>();
                for (int i = 0; i < 60; i++) {
                    Action action = anyAction(world, random);
                    if (action != null) {
                        world.perform(action);
                    }
                    List<String> now = world.observer().assessment().stopped();
                    assertEquals(stopped, now.stream().filter(stopped::contains).toList(),
                            "seed " + seed + " step " + i);
                    stopped = now;
                }
                found += stopped.size();
                List<ObserverView.Group> groups = world.observer().groups();
                assertEquals("NO_VIOLATION_SEEN", world.observer().assessment().safety());
                for (ObserverView.Group group : groups) {
                    if (group.availability().equals("CLOSED")) {
                        continue;
                    }
                    long unused = group.lastTicket();
                    assertEquals(!group.availability().equals("STOPPED"),
                            canBeAdmittedAfterAll(world, unused), "seed " + seed + " " + group);
                }
            }
        }
        assertTrue(found > 10, "only " + found + " groups had stopped, so this shows little");
    }

    /** Never the last ticket of a group, and never the end of the event, so that there is something to try. */
    private static Action anyAction(World world, Random random) {
        List<Action> possible = new ArrayList<>();
        String one = SCANNERS.get(random.nextInt(SCANNERS.size()));
        String group = "Blue 0" + (1 + random.nextInt(8));
        possible.add(new Action.Scan(one, 1 + 125L * random.nextInt(8) + random.nextInt(100)));
        possible.add(new Action.RequestTransfer(random.nextBoolean() ? "E" : "F", group,
                SCANNERS.get(random.nextInt(SCANNERS.size()))));
        for (Action action : List.of(new Action.Restart(one), new Action.PowerOff(one),
                new Action.PowerOn(one), new Action.Disconnect(one), new Action.Reconnect(one))) {
            possible.add(action);
        }
        if (random.nextInt(6) == 0) {
            possible.add(new Action.Lose(one));
        }
        for (Message message : world.simulation.latest().messages()) {
            possible.add(new Action.Deliver(message.id(), null));
            possible.add(new Action.Deliver(message.id(), one));
            possible.add(new Action.Drop(message.id()));
            possible.add(new Action.Delay(message.id(), 1 + random.nextInt(4)));
            if (message.type() == Message.Type.REQUEST) {
                possible.add(new Action.CommitTransfer(
                        SyntheticEvent.nameOf(message.to()), message.id()));
            }
        }
        List<Action> now = possible.stream().filter(action -> world.obstacle(action) == null).toList();
        return now.isEmpty() ? null : now.get(random.nextInt(now.size()));
    }

    /** Switches on whatever can be switched on, shows every code again, and tries the ticket everywhere. */
    private static boolean canBeAdmittedAfterAll(World world, long ticket) {
        for (String scanner : SCANNERS) {
            tryTo(world, new Action.PowerOn(scanner));
        }
        for (Message message : world.simulation.latest().messages()) {
            tryTo(world, new Action.Deliver(message.id(), null));
        }
        for (String scanner : SCANNERS) {
            Action scan = new Action.Scan(scanner, ticket);
            if (world.obstacle(scan) == null && world.scan(scanner, ticket).equals("ADMITTED")) {
                return true;
            }
        }
        return false;
    }

    private static void tryTo(World world, Action action) {
        if (world.obstacle(action) == null) {
            world.perform(action);
        }
    }

    private static void handOverUpTo(World world, int point, String from, String to) {
        String request = point >= 1 ? world.request(to, BLUE_02, from) : null;
        if (point >= 2) {
            world.deliver(request);
        }
        if (point >= 3) {
            world.perform(new Action.CommitTransfer(from, request));
        }
        if (point >= 4) {
            world.deliver(world.newest(Message.Type.GRANT));
        }
        if (point >= 5) {
            world.deliver(world.newest(Message.Type.RECEIPT));
        }
    }

    private static ObserverView.Group group(ObserverView view, String label) {
        return view.groups().stream().filter(group -> group.label().equals(label))
                .findFirst().orElseThrow();
    }
}
