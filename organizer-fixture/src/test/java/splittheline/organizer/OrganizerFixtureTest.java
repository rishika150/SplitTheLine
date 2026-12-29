package splittheline.organizer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import splittheline.core.EventManifest;
import splittheline.core.EventStart;
import splittheline.core.Fingerprint;
import splittheline.core.SignedManifest;
import splittheline.core.Ticket;
import splittheline.core.Venue;
import splittheline.qr.QrSymbol;

class OrganizerFixtureTest {
    @TempDir Path directory;

    @Test
    void whatIsWrittenCanBeReadAndVerified() throws Exception {
        Path output = directory.resolve("event");
        OrganizerFixture.write(output, List.of(1L, 145L), Map.of(Venue.E, Venue.keyOf(Venue.E)));

        SignedManifest signed = SignedManifest.decode(Pictures.read(output.resolve("event.png")));
        EventManifest manifest = signed.manifest();
        signed.verify(manifest.issuerKey());
        EventStart.decode(Pictures.read(output.resolve("start.png"))).verify(manifest);
        Ticket ticket = Ticket.decode(
                Pictures.read(OrganizerFixture.ticketFile(output, 145)));
        ticket.verify(manifest);

        assertEquals(145, ticket.number());
        assertEquals("Blue 02", manifest.groupOfTicket(145).label());
        assertTrue(manifest.enrolls(Venue.E, Venue.keyOf(Venue.E)) && manifest.isSpare(Venue.E));
        assertFalse(manifest.isSpare(4));
        assertTrue(Files.readString(output.resolve("index.html"))
                .contains(Fingerprint.of(manifest)));
    }

    @Test
    void aPhonesKeyIsReadFromAPicture() throws Exception {
        Path picture = directory.resolve("phone.png");
        Pictures.write(QrSymbol.of(Venue.keyOf(Venue.A).getEncoded()), picture);

        assertEquals(Fingerprint.of(Venue.keyOf(Venue.A)),
                Fingerprint.of(OrganizerFixture.keyIn(picture)));
    }

    @Test
    void anEarlierEventIsNeverOverwritten() {
        assertThrows(FileAlreadyExistsException.class,
                () -> OrganizerFixture.write(directory, List.of(1L), Map.of()));
        assertThrows(IOException.class, () -> Pictures.read(directory.resolve("missing.png")));
    }

    @Test
    void ticketsAreGivenAsRanges() {
        assertEquals(List.of(1L, 2L, 3L, 300L), OrganizerFixture.numbers("1-3,300"));
        assertEquals(0, FixtureEvent.deviceNamed("G"));
        assertEquals(5, FixtureEvent.deviceNamed("E"));
    }
}
