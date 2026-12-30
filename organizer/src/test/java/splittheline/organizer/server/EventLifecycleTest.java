package splittheline.organizer.server;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpRequest.BodyPublishers;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DataAccessException;
import splittheline.core.EventStart;
import splittheline.core.Fingerprint;
import splittheline.core.SignedManifest;
import splittheline.core.Ticket;
import splittheline.organizer.server.Browser.Answer;
import splittheline.qr.QrSymbol;
import tools.jackson.databind.JsonNode;

/** From a draft to an open event, and what cannot be done on the way. */
class EventLifecycleTest {
    @TempDir Path directory;

    private final TestServer server = TestServer.get();
    private Browser organizer;

    @BeforeEach
    void signIn() throws Exception {
        organizer = server.signedIn();
    }

    @Test
    void anEventIsPlannedSealedAndOpened() throws Exception {
        try (Fair fair = new Fair(organizer, directory)) {
            JsonNode draft = fair.view();
            assertEquals("DRAFT", draft.path("phase").asString());
            assertTrue(draft.path("report").isNull());
            assertEquals("Blue 02", draft.path("lanes").path(1).path("label").asString());
            assertEquals(126, draft.path("lanes").path(1).path("firstTicket").asInt());

            fair.seal();
            JsonNode sealed = fair.view();
            assertEquals(Fingerprint.of(fair.manifest), sealed.path("fingerprint").asString());
            assertTrue(sealed.path("fitsOneCode").asBoolean());
            for (int device = 1; device <= 4; device++) {
                assertTrue(fair.manifest.enrolls(device, fair.key(device).getPublic()));
            }
            Ticket ticket = Ticket.decode(fair.picture("/tickets/500.png"));
            ticket.verify(fair.manifest);
            assertEquals(500, ticket.number());
            assertEquals(404, organizer.get(fair.path + "/tickets/501.png").status());
            assertArrayEquals(fair.picture("/codes/event.png"),
                    organizer.get(fair.path + "/codes/event.file").body());

            // The opening code is what opens a phone, so it is not there before.
            assertEquals("WRONG_PHASE", organizer.get(fair.path + "/codes/start.png").code());
            Answer early = organizer.post(fair.path + "/open", Map.of("without", List.of()));
            assertEquals("PHONES_NOT_READY", early.code());
            assertEquals("A B C D", early.reason());

            for (int device = 1; device <= 3; device++) {
                fair.phone(device).handIn();
            }
            assertTrue(fair.view().path("phones").path(0).path("joined").asBoolean());
            assertFalse(fair.view().path("phones").path(3).path("joined").asBoolean());
            assertEquals("D", organizer.post(
                    fair.path + "/open", Map.of("without", List.of(3))).reason());
            fair.ok(organizer.post(fair.path + "/open", Map.of("without", List.of(4))));
            EventStart.decode(fair.picture("/codes/start.png")).verify(fair.manifest);
            assertEquals("OPEN", fair.view().path("phase").asString());
        }
    }

    @Test
    void aSealedEventCannotBeChangedByAnybody() throws Exception {
        try (Fair fair = new Fair(organizer, directory)) {
            fair.seal();
            byte[] code = fair.picture("/codes/event.png");
            for (Answer answer : List.of(organizer.put(fair.path, Fair.plan("Another")),
                    organizer.delete(fair.path), organizer.post(fair.path + "/seal", null),
                    organizer.delete(fair.path + "/phones/1"),
                    organizer.upload(fair.path + "/phones/1", "application/octet-stream",
                            IssuerKeys.generate().getPublic().getEncoded()),
                    organizer.post(fair.path + "/phones/1/pairing", null))) {
                assertEquals(409, answer.status());
                assertEquals("WRONG_PHASE", answer.code());
            }
            UUID id = fair.manifest.eventId();
            for (String attack : List.of(
                    "UPDATE event SET manifest = '\\x00' WHERE id = :id",
                    "UPDATE event SET tickets = 9 WHERE id = :id",
                    "DELETE FROM event WHERE id = :id",
                    "UPDATE phone SET public_key = NULL WHERE event_id = :id",
                    "DELETE FROM lane WHERE event_id = :id",
                    "INSERT INTO phone (event_id, device, role) VALUES (:id, 9, 'SPARE')",
                    "UPDATE ticket SET envelope = '\\x00' WHERE event_id = :id",
                    "DELETE FROM ticket WHERE event_id = :id",
                    "UPDATE history SET what = 'x' WHERE event_id = :id",
                    "DELETE FROM history WHERE event_id = :id")) {
                assertThrows(DataAccessException.class,
                        () -> server.sql().sql(attack).param("id", id).update(), attack);
            }
            assertArrayEquals(code, fair.picture("/codes/event.png"));
        }
    }

    @Test
    void plansThatBreakARuleAreRefusedAtOnce() throws Exception {
        Map<String, Object> good = Fair.plan("Rules");
        for (Map.Entry<String, Object> wrong : Map.of("name", (Object) " ", "tickets", 499_999,
                "maxTransfers", 3, "scanners", 1, "spares", -1, "lanes", List.of()).entrySet()) {
            Map<String, Object> plan = new HashMap<>(good);
            plan.put(wrong.getKey(), wrong.getValue());
            Answer answer = organizer.post("/v1/events", plan);
            assertEquals(400, answer.status(), wrong.getKey());
            assertNotEquals("", answer.reason(), wrong.getKey());
        }
        assertEquals(400, organizer.post("/v1/events", Map.of("nonsense", 1)).status());
    }

    @Test
    void aDraftKeepsRegisteredPhonesWhenItChanges() throws Exception {
        try (Fair fair = new Fair(organizer, directory)) {
            organizer.upload(fair.path + "/phones/1", "image/png", Pictures.png(
                    QrSymbol.of(fair.key(1).getPublic().getEncoded())));
            fair.ok(organizer.put(fair.path, Fair.plan("Renamed fair")));

            assertEquals("Renamed fair", fair.view().path("name").asString());
            assertEquals(Fingerprint.of(fair.key(1).getPublic()),
                    fair.view().path("phones").path(0).path("fingerprint").asString());
            Answer missing = organizer.post(fair.path + "/seal", null);
            assertEquals("PHONES_MISSING", missing.code());
            assertEquals("B C D", missing.reason());

            assertEquals("PHONE", organizer.upload(fair.path + "/phones/2",
                    "application/octet-stream", fair.key(1).getPublic().getEncoded()).reason());
            assertEquals("PLACE", organizer.upload(fair.path + "/phones/1",
                    "application/octet-stream", fair.key(2).getPublic().getEncoded()).reason());
            assertEquals("BAD_KEY", organizer.upload(fair.path + "/phones/2",
                    "application/octet-stream", new byte[] {1, 2, 3}).reason());
            assertEquals("NO_CODE_FOUND", organizer.upload(fair.path + "/phones/2",
                    "image/png", new byte[] {1, 2, 3}).code());
            fair.ok(organizer.delete(fair.path));
            assertEquals(404, organizer.get(fair.path).status());
        }
    }

    /** Two people press the button at once. The event is signed once, with one key. */
    @Test
    void sealingAtOnceHappensOnce() throws Exception {
        try (Fair fair = new Fair(organizer, directory)) {
            for (int device = 1; device <= 4; device++) {
                organizer.upload(fair.path + "/phones/" + device, "application/octet-stream",
                        fair.key(device).getPublic().getEncoded());
            }
            List<Integer> answers = atOnce(6, () -> organizer.post(fair.path + "/seal", null).status());
            assertEquals(1, answers.stream().filter(status -> status == 204).count());
            assertEquals(5, answers.stream().filter(status -> status == 409).count());
            SignedManifest manifest = SignedManifest.decode(fair.picture("/codes/event.png"));
            Ticket.decode(fair.picture("/tickets/1.png")).verify(manifest.manifest());
        }
    }

    /** The database alone is not enough to issue a ticket, and one event's key is no use for another. */
    @Test
    void theIssuersKeyIsOnlyStoredEncrypted() throws Exception {
        try (Fair fair = new Fair(organizer, directory)) {
            fair.seal();
            byte[] stored = server.sql().sql("SELECT issuer_key FROM event WHERE id = :id")
                    .param("id", fair.manifest.eventId()).query(byte[].class).single();
            IssuerKeys keys = server.bean(IssuerKeys.class);
            byte[] plain = keys.decrypt(stored, fair.manifest.eventId()).getEncoded();

            assertFalse(new String(stored, java.nio.charset.StandardCharsets.ISO_8859_1).contains(
                    new String(plain, 40, 20, java.nio.charset.StandardCharsets.ISO_8859_1)));
            assertThrows(IllegalStateException.class, () -> keys.decrypt(stored, UUID.randomUUID()));
            assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(
                    Files.getPosixFilePermissions(server.directory.resolve(IssuerKeys.FILE))));
        }
    }

    /** The largest event that is allowed: every ticket is signed and stored, or none. */
    @Test
    void aLargeEventCanBeSealed() throws Exception {
        int tickets = 100_000;
        List<Map<String, Object>> lanes = new ArrayList<>();
        for (int i = 0; i < tickets / 125; i++) {
            lanes.add(Map.of("position", i, "label", "Lane " + (i + 1), "owner", i % 18 + 1));
        }
        String path = "/v1/events/" + organizer.post("/v1/events", Map.of("name", "Large", "tickets",
                tickets, "maxTransfers", 2, "scanners", 18, "spares", 2, "lanes", lanes))
                .json().path("id").asString();
        for (int device = 1; device <= 20; device++) {
            assertEquals(204, organizer.upload(path + "/phones/" + device, "application/octet-stream",
                    IssuerKeys.generate().getPublic().getEncoded()).status());
        }
        long before = System.nanoTime();
        // As long as the page waits for it, because a small computer needs more than half a minute.
        assertEquals(204, organizer.send(organizer.request(path + "/seal").timeout(Duration.ofMinutes(5))
                .POST(BodyPublishers.noBody())).status());
        long sealed = System.nanoTime();
        JsonNode view = organizer.get(path).json();
        long shown = System.nanoTime();

        assertFalse(view.path("fitsOneCode").asBoolean());
        assertEquals("EVENT_CODE", organizer.get(path + "/codes/event.png").reason());
        SignedManifest event = SignedManifest.decode(organizer.get(path + "/codes/event.file").body());
        Ticket last = Ticket.decode(Pictures.read(
                organizer.get(path + "/tickets/" + tickets + ".png").body()));
        last.verify(event.manifest());
        System.out.printf("evidence: %d tickets sealed in %d ms, shown in %d ms%n", tickets,
                (sealed - before) / 1_000_000, (shown - sealed) / 1_000_000);
    }

    static <T> List<T> atOnce(int times, Callable<T> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(times);
        try {
            CyclicBarrier start = new CyclicBarrier(times);
            List<Future<T>> running = new ArrayList<>();
            for (int i = 0; i < times; i++) {
                running.add(pool.submit(() -> {
                    start.await();
                    return task.call();
                }));
            }
            List<T> results = new ArrayList<>();
            for (Future<T> one : running) {
                results.add(one.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
