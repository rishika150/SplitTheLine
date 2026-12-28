package splittheline.simulator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static splittheline.simulator.World.BLUE_02;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** What becomes of a committed message when a scanner goes away for a while, or for good. */
class MessageLossTest {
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
        assertTrue(Files.notExists(world.directory), "a closed simulation leaves nothing behind");
    }

    /** Being off for a while and a restart are the same to a message that was committed. */
    @Test
    void aGrantAndAReceiptSurviveTheirScannerBeingAway() {
        String grant = world.export(BLUE_02, "A", "E");
        away("A");
        assertEquals("SENT_UNCONFIRMED", world.status("A", BLUE_02));
        assertEquals("IMPORTED", world.deliver(grant));

        String receipt = world.newest(Message.Type.RECEIPT);
        away("E");
        assertEquals("ACTIVE", world.status("E", BLUE_02));
        assertEquals("ACKNOWLEDGED", world.deliver(receipt));
        assertEquals("VERIFIED", world.monitor());
    }

    private void away(String scanner) {
        List<Message> before = world.simulation.latest().messages();
        world.perform(new Action.PowerOff(scanner));
        world.perform(new Action.PowerOn(scanner));
        world.perform(new Action.Restart(scanner));
        assertEquals(before, world.simulation.latest().messages());
    }

    @Test
    void aMessageCannotBeShownWhileItsOnlyScannerIsOff() {
        String grant = world.export(BLUE_02, "A", "E");
        world.perform(new Action.PowerOff("A"));

        assertEquals(Obstacle.SENDER_CANNOT_SHOW,
                world.obstacle(new Action.Deliver(grant, null)));

        world.perform(new Action.PowerOn("A"));
        assertEquals("IMPORTED", world.deliver(grant));
    }

    @Test
    void anImportedGroupDoesNotNeedItsSenderAnyMore() {
        world.deliver(world.export(BLUE_02, "A", "E"));
        world.perform(new Action.Lose("A"));

        assertEquals("ACTIVE", world.status("E", BLUE_02));
        assertEquals("ALREADY_ADMITTED", world.scan("E", 145));
        assertEquals("ADMITTED", world.scan("E", 146));
        world.perform(new Action.Restart("E"));
        assertEquals("IMPORTED", world.deliver(world.export(BLUE_02, "E", "F")));
        assertEquals("ADMITTED", world.scan("F", 147));
    }

    /** The grant is lost with A. That stops the group, and gives it to nobody. */
    @Test
    void aLostScannerTakesItsUnreadGrantWithIt() {
        String grant = world.export(BLUE_02, "A", "E");
        world.perform(new Action.Drop(grant));
        world.perform(new Action.Lose("A"));

        assertEquals(Obstacle.SENDER_CANNOT_SHOW,
                world.obstacle(new Action.Deliver(grant, null)));
        assertEquals(Obstacle.SCANNER_LOST, world.obstacle(new Action.PowerOn("A")));
        assertEquals("REQUESTED", world.status("E", BLUE_02));
        assertEquals("TRANSFER_PENDING", world.scan("E", 146));
        assertEquals("ADMITTED", world.scan("B", 251));
    }

    @Test
    void losingMessagesNeverGivesAGroupBack() {
        String grant = world.export(BLUE_02, "A", "E");
        for (int i = 0; i < 3; i++) {
            world.perform(new Action.Drop(grant));
            world.perform(new Action.Restart("A"));
            assertEquals("TRANSFER_PENDING", world.scan("A", 146));
        }
        world.deliver(grant);
        world.perform(new Action.Lose("E"));

        assertEquals("TRANSFER_PENDING", world.scan("A", 146), "nor does losing the new holder");
        assertEquals("SENT_UNCONFIRMED", world.status("A", BLUE_02));
        assertEquals("INSUFFICIENT_EVIDENCE", world.monitor());
    }

    /**
     * The simulation assumes that whoever has read a code may have kept a picture of it. F could not
     * use the grant itself, but E can use F's picture, because the grant is for E and still genuine.
     */
    @Test
    void aPictureOfAReadCodeCanStandInForItsSender() {
        String grant = world.export(BLUE_02, "A", "E");
        assertEquals("NOT_FOR_THIS_DEVICE", world.deliver(grant, "F"));
        world.perform(new Action.Lose("A"));

        assertEquals("IMPORTED", world.deliver(grant));

        assertEquals("ACTIVE", world.status("E", BLUE_02));
        assertEquals("ALREADY_ADMITTED", world.scan("E", 145), "with everything A had recorded");
    }
}
