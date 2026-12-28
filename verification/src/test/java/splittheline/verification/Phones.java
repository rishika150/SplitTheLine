package splittheline.verification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static splittheline.core.Venue.A;
import static splittheline.core.Venue.BLUE_02;
import static splittheline.core.Venue.E;
import static splittheline.core.Venue.F;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import splittheline.core.Bytes;
import splittheline.core.Venue;
import splittheline.core.scanner.Decision;
import splittheline.core.scanner.LocalSnapshot;
import splittheline.core.scanner.Outcome;
import splittheline.core.scanner.StoreException;

/** The phones of one venue, each opened when it is first needed. */
final class Phones implements AutoCloseable {
    final Venue venue;
    private final Path directory;
    private final Map<Integer, Phone> phones = new TreeMap<>();

    Phones(Venue venue, Path directory) throws Exception {
        this.venue = venue;
        this.directory = Files.createTempDirectory(directory, "venue");
    }

    Path directory() {
        return directory;
    }

    Phone get(int id) throws Exception {
        Phone phone = phones.get(id);
        if (phone == null) {
            phone = Phone.ready(venue, id, directory);
            phones.put(id, phone);
        }
        return phone;
    }

    /** Requests, exports, imports and acknowledges, and returns the grant. */
    Bytes handOver(long group, int from, int to) throws Exception {
        Bytes grant = export(group, from, to);
        Bytes receipt = get(to).expect(Outcome.IMPORTED, get(to).receive(grant));
        get(from).expect(Outcome.ACKNOWLEDGED, get(from).acknowledge(receipt));
        return grant;
    }

    /** Stops with the grant in transit. */
    Bytes export(long group, int from, int to) throws Exception {
        Bytes request = get(to).expect(Outcome.REQUESTED, get(to).request(group, from));
        return get(from).expect(Outcome.EXPORTED, get(from).export(request));
    }

    void moveBlue02ToF() throws Exception {
        handOver(BLUE_02, A, E);
        handOver(BLUE_02, E, F);
    }

    interface Attempt {
        Decision run() throws Exception;
    }

    /** The command is refused, and leaves the phone exactly as it was, also after a restart. */
    static Decision assertUnchanged(Phone phone, Outcome expected, Attempt attempt)
            throws Exception {
        LocalSnapshot before = phone.snapshot();
        Decision decision = attempt.run();
        assertEquals(expected, decision.outcome(), decision.toString());
        assertEquals(before, phone.snapshot());
        phone.restart();
        assertEquals(before, phone.snapshot());
        return decision;
    }

    @Override
    public void close() throws StoreException {
        for (Phone phone : phones.values()) {
            phone.close();
        }
    }
}
