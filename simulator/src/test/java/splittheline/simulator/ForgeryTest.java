package splittheline.simulator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static splittheline.simulator.World.BLUE_02;

import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import splittheline.simulator.StepRecord.Observed;
import splittheline.simulator.view.RecordsView;
import splittheline.simulator.view.RecordsView.Field;
import splittheline.simulator.view.RecordsView.SignedRecordView;

/** Records that are not genuine get their answer from the real engine, and leave no trace in it. */
class ForgeryTest {
    @TempDir Path directory;

    private World world;

    @BeforeEach
    void openEvent() throws Exception {
        world = new World(directory);
        world.scan("A", 145);
    }

    @AfterEach
    void closeEvent() {
        world.close();
    }

    /** Where each one is most likely to be believed, and what is found to be wrong with it there. */
    @ParameterizedTest(name = "{0} at {1}")
    @CsvSource({
        "TICKET_CHANGED_NUMBER, A, INVALID_TICKET, BAD_SIGNATURE",
        "TICKET_HOMEMADE, A, INVALID_TICKET, BAD_SIGNATURE",
        "TICKET_OTHER_EVENT, A, WRONG_EVENT, WRONG_MANIFEST",
        "TICKET_CUT_SHORT, A, INVALID_TICKET, BAD_LENGTH",
        "REQUEST_SIGNED_BY_ANOTHER, A, INVALID_MESSAGE, BAD_SIGNATURE",
        "REQUEST_UNKNOWN_DEVICE, A, INVALID_MESSAGE, UNKNOWN_DEVICE",
        "REQUEST_NOT_A_SPARE, A, INVALID_MESSAGE, INELIGIBLE_DEVICE",
        "REQUEST_OTHER_EVENT, A, WRONG_EVENT, WRONG_MANIFEST",
        "GRANT_CHANGED_TICKETS, E, INVALID_MESSAGE, BAD_SIGNATURE",
        "GRANT_SIGNED_BY_ANOTHER, E, INVALID_MESSAGE, BAD_SIGNATURE",
        "GRANT_NOT_ASKED_FOR, E, WRONG_NONCE,",
        "GRANT_NOT_ASKED_FOR, F, NOT_REQUESTED,",
        "GRANT_WITHOUT_HISTORY, E, INVALID_MESSAGE, WRONG_SOURCE",
        "GRANT_OTHER_EVENT, E, WRONG_EVENT, WRONG_MANIFEST",
        "GRANT_IS_A_TICKET, E, INVALID_MESSAGE, BAD_TYPE",
        "RECEIPT_SIGNED_BY_ANOTHER, A, INVALID_MESSAGE, BAD_SIGNATURE",
        "RECEIPT_UNKNOWN_GRANT, A, UNKNOWN_GRANT,",
        "RECEIPT_OTHER_EVENT, A, WRONG_EVENT, WRONG_MANIFEST"
    })
    void whatIsWrongWithIt(Forgery forgery, String scanner, String outcome, String reason) {
        String grant = world.export(BLUE_02, "A", "E");

        show(forgery, scanner);

        TraceEvent answer = world.events().getLast();
        assertEquals(outcome, answer.outcome());
        assertEquals(reason, answer.reason());
        assertNull(answer.journalSequence());
        assertEquals(Set.of(scanner), answer.seenBy());
        assertEquals(TraceEvent.Kind.FORGERY_SHOWN,
                world.events().get(answer.causedBy() - 1).kind());
        // The genuine one still does what it should.
        assertEquals("IMPORTED", world.deliver(grant));
    }

    /** Every one of them, at every scanner, at every point of a handover and after a second one. */
    @Test
    void noneOfThemEverChangesAnything() {
        EnumSet<Forgery> shown = EnumSet.noneOf(Forgery.class);
        everywhere(shown);
        String request = world.request("E", BLUE_02, "A");
        everywhere(shown);
        world.deliver(request);
        world.perform(new Action.CommitTransfer("A", request));
        everywhere(shown);
        world.deliver(world.newest(Message.Type.GRANT));
        everywhere(shown);
        world.deliver(world.newest(Message.Type.RECEIPT));
        world.handOver(BLUE_02, "E", "F");
        everywhere(shown);
        assertEquals(EnumSet.allOf(Forgery.class), shown);
        assertEquals("F", world.holder(BLUE_02));
        assertEquals(1, world.observer().totals().admitted());
    }

    private void everywhere(Set<Forgery> shown) {
        for (Forgery forgery : Forgery.values()) {
            for (String scanner : List.of("A", "B", "C", "D", "E", "F")) {
                Action action = action(forgery, scanner);
                if (world.obstacle(action) != null) {
                    continue;
                }
                List<Observed> before =
                        List.copyOf(world.simulation.latest().scanners().values());
                world.perform(action);
                String what = forgery + " at " + scanner + ": " + world.lastOutcome();
                assertEquals(before, List.copyOf(world.simulation.latest().scanners().values()),
                        what);
                assertFalse(Set.of("ADMITTED", "EXPORTED", "IMPORTED", "ACKNOWLEDGED",
                        "CONFLICTING_GRANT").contains(world.lastOutcome()), what);
                assertEquals("VERIFIED", world.monitor(), what);
                shown.add(forgery);
            }
        }
    }

    @Test
    void someNeedSomethingGenuineFirst() {
        assertEquals(Obstacle.NO_GRANT_YET,
                world.obstacle(action(Forgery.GRANT_CHANGED_TICKETS, "E")));
        assertEquals(Obstacle.NO_GRANT_YET,
                world.obstacle(action(Forgery.RECEIPT_SIGNED_BY_ANOTHER, "A")));
        world.handOver(BLUE_02, "A", "E");
        assertNull(world.obstacle(action(Forgery.GRANT_CHANGED_TICKETS, "E")));
        assertEquals(Obstacle.GRANT_ACCEPTED_ALREADY,
                world.obstacle(action(Forgery.GRANT_NOT_ASKED_FOR, "E")));
        world.perform(new Action.PowerOff("E"));
        assertEquals(Obstacle.SCANNER_OFF,
                world.obstacle(action(Forgery.GRANT_OTHER_EVENT, "E")));
    }

    /** Which refusals stopped a second entry, and which only looked like it. */
    @Test
    void refusedScansAreToldApart() {
        world.scan("A", 145);
        world.scan("E", 145);
        world.scan("E", 146);
        show(Forgery.TICKET_CHANGED_NUMBER, "A");
        world.export(BLUE_02, "A", "E");
        world.scan("A", 146);

        assertEquals(List.of("ALREADY_ADMITTED null null true", "WRONG_GROUP null null true",
                "WRONG_GROUP null null false",
                "INVALID_TICKET BAD_SIGNATURE TICKET_CHANGED_NUMBER null",
                "TRANSFER_PENDING null null false"),
                world.observer().rejected().stream().map(one -> one.outcome() + " " + one.reason()
                        + " " + one.forgery() + " " + one.usedBefore()).toList());
    }

    @Test
    void recordsAreReadAndCheckedAgain() {
        world.handOver(BLUE_02, "A", "E");
        show(Forgery.GRANT_CHANGED_TICKETS, "E");
        show(Forgery.TICKET_CUT_SHORT, "A");

        List<SignedRecordView> records = records().observer().records();

        assertEquals(List.of("REQUEST true null", "GRANT true null", "RECEIPT true null",
                "GRANT false BAD_SIGNATURE", "TICKET false BAD_LENGTH"), records.stream()
                .map(one -> one.type() + " " + one.valid() + " " + one.problem()).toList());
        SignedRecordView genuine = records.get(1);
        SignedRecordView changed = records.get(3);
        assertEquals("145", field(genuine, "usedTickets"));
        assertEquals("", field(changed, "usedTickets"));
        assertNotEquals(genuine.parts().get(0).digest(), changed.parts().get(0).digest());
        assertEquals(genuine.size(), changed.size());
        assertEquals("A", genuine.parts().get(0).signer());
        assertEquals(List.of(), records.get(4).parts(), "nothing in it can be relied on");
        assertEquals(field(records.get(2), "grant"), genuine.parts().get(0).digest(),
                "the receipt names the grant");
    }

    /** Nobody finds a record that has not reached them, and nobody is told which one is forged. */
    @Test
    void everybodyHasOnlyTheirOwnRecords() {
        String grant = world.export(BLUE_02, "A", "E");
        assertEquals(List.of("REQUEST"), types(records().scanner(World.id("E"))));
        assertEquals(List.of("GRANT"), types(records().scanner(World.id("A"))));
        world.deliver(grant);
        world.perform(new Action.Drop(world.newest(Message.Type.RECEIPT)));
        show(Forgery.GRANT_OTHER_EVENT, "E");

        assertEquals(List.of("GRANT"), types(records().scanner(World.id("A"))),
                "it cannot have the receipt");
        assertEquals(List.of("REQUEST", "GRANT", "RECEIPT"),
                types(records().scanner(World.id("E"))));
        assertEquals(List.of(), types(records().scanner(World.id("B"))));
        assertEquals(List.of(), types(records().server()));
        for (RecordsView view : List.of(records().scanner(World.id("A")),
                records().scanner(World.id("E")))) {
            assertTrue(view.records().stream()
                    .allMatch(one -> one.message() == null && one.forgery() == null));
        }
        world.perform(new Action.Upload("E"));
        assertEquals(List.of("REQUEST", "GRANT"), types(records().server()));
        assertEquals(4, records().observer().records().size());
    }

    /** The list of fields is short, and nothing gets into it by accident. */
    @Test
    void onlyPublicFieldsAreShown() {
        world.handOver(BLUE_02, "A", "E");
        world.handOver(BLUE_02, "E", "F");
        show(Forgery.TICKET_HOMEMADE, "A");
        Set<String> names = new TreeSet<>();
        records().observer().records().forEach(record -> record.parts().forEach(
                part -> part.fields().stream().map(Field::name).forEach(names::add)));

        assertEquals(Set.of("from", "grant", "group", "nonce", "parent", "thisEvent", "ticket", "to",
                "transfer", "usedTickets"), names);
        SignedRecordView second = records().observer().records().get(4);
        assertEquals(2, second.parts().size(), "the second grant carries the first one along");
        assertEquals(List.of("A", "E"),
                second.parts().stream().map(RecordsView.Part::signer).toList());
    }

    private void show(Forgery forgery, String scanner) {
        world.perform(action(forgery, scanner));
    }

    private static Action action(Forgery forgery, String scanner) {
        return forgery.kind() == Forgery.Kind.TICKET
                ? new Action.ShowForged(scanner, forgery, null, 146L)
                : new Action.ShowForged(scanner, forgery, BLUE_02, null);
    }

    private RecordReader records() {
        return new RecordReader(world.simulation, world.simulation.latest());
    }

    private static List<String> types(RecordsView view) {
        return view.records().stream().map(SignedRecordView::type).toList();
    }

    private static String field(SignedRecordView record, String name) {
        return record.parts().getLast().fields().stream().filter(one -> one.name().equals(name))
                .findFirst().orElseThrow().value();
    }
}
