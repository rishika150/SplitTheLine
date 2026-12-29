package splittheline.organizer.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DataAccessException;
import splittheline.core.scanner.Command;
import splittheline.core.scanner.Outcome;
import splittheline.evidence.EvidenceBatch;
import splittheline.evidence.RefusedScan;
import splittheline.organizer.server.Browser.Answer;
import splittheline.qr.QrSymbol;
import tools.jackson.databind.JsonNode;

/** What becomes of evidence: late, twice, in parts, in the wrong order, forged and contradictory. */
class EvidenceTest {
    private static final int A = 1;
    private static final int B = 2;
    private static final int C = 3;
    private static final int D = 4;

    @TempDir Path directory;

    private final TestServer server = TestServer.get();
    private Browser organizer;

    @BeforeEach
    void signIn() throws Exception {
        organizer = server.signedIn();
    }

    /** A admits 145 and gives Blue 02 to C, which admits 146. */
    private Fair played() throws Exception {
        Fair fair = new Fair(organizer, directory).open();
        assertEquals(Outcome.ADMITTED, fair.admit(A, 145));
        assertEquals(Outcome.ALREADY_ADMITTED, fair.admit(A, 145));
        assertEquals(Outcome.WRONG_GROUP, fair.admit(C, 145));
        fair.handOver(Fair.BLUE_02, A, C);
        assertEquals(Outcome.ALREADY_ADMITTED, fair.admit(C, 145));
        assertEquals(Outcome.ADMITTED, fair.admit(C, 146));
        return fair;
    }

    /** S09, over HTTP: the spare first, a batch twice, a missing sequence that arrives later. */
    @Test
    void delayedUploadsGoFromPendingToReconciled() throws Exception {
        try (Fair fair = played()) {
            assertEquals("INCOMPLETE", fair.status());
            // As long as the doors are open, nothing is said to be missing.
            assertEquals(List.of(), fair.incidents());
            fair.closeAll();
            assertEquals(4, fair.incidents().size());

            assertEquals("ACCEPTED", Fair.outcome(fair.phone(C).handIn()));
            JsonNode first = fair.view().path("report");
            assertEquals(1, first.path("totals").path("admitted").asInt());
            assertEquals(1, first.path("totals").path("unexplained").asInt());
            assertTrue(fair.incidents().contains("UNEXPLAINED_USE:phone-1:lane-1"));

            assertEquals("REPEATED", Fair.outcome(fair.phone(C).handIn()));
            assertEquals(first, fair.view().path("report"));

            int end = fair.phone(A).journal().size();
            fair.phone(A).handIn(List.of(fair.phone(A).part(1, 2), fair.phone(A).part(5, end)));
            JsonNode phoneA = fair.view().path("phones").path(0);
            assertEquals("GAPS", phoneA.path("journal").asString());
            assertEquals(3, phoneA.path("missing").path(0).path("first").asInt());
            assertEquals(4, phoneA.path("missing").path(0).path("last").asInt());
            fair.phone(B).handIn();
            fair.phone(D).handIn();
            assertEquals(List.of("MISSING_ENTRIES:phone-1", "UNEXPLAINED_USE:phone-1:lane-1"),
                    fair.incidents());
            Answer early = organizer.post(fair.path + "/conclude", null);
            assertEquals("NOT_RECONCILED", early.code());
            assertEquals("INCOMPLETE", early.reason());

            fair.phone(A).handIn(List.of(fair.phone(A).part(3, 4)));
            JsonNode done = fair.view().path("report");
            assertEquals("RECONCILED", done.path("status").asString());
            assertEquals(2, done.path("totals").path("admitted").asInt());
            assertEquals(0, done.path("totals").path("admittedAgain").asInt());
            fair.ok(organizer.post(fair.path + "/conclude", null));
            assertEquals("CONCLUDED", fair.view().path("phase").asString());

            JsonNode incident = organizer.get(
                    fair.path + "/incidents/MISSING_ENTRIES:phone-1").json();
            assertEquals("CLEARED", incident.path("state").asString());
            List<String> steps = new ArrayList<>();
            incident.path("history").forEach(item -> steps.add(item.path("what").asString()));
            assertEquals(List.of("FOUND", "CLEARED"), steps);
        }
    }

    /** S12, over HTTP: a phone with two histories. Both are kept, and nobody can conclude the event. */
    @Test
    void conflictingHistoriesPreventConclusionForGood() throws Exception {
        try (Fair fair = new Fair(organizer, directory).open()) {
            fair.admit(A, 145);
            Fair.Phone copy = fair.phone(A).copy();
            assertEquals(Outcome.ADMITTED, fair.admit(A, 146));
            assertEquals(Outcome.ADMITTED, copy.admit(147));
            assertEquals(Outcome.ADMITTED, copy.admit(146));
            fair.closeAll();
            for (int device = 1; device <= 4; device++) {
                fair.phone(device).handIn();
            }
            assertEquals("RECONCILED", fair.status());
            fair.ok(organizer.post(fair.path + "/conclude", null));

            assertTrue(fair.view().path("conclusion").path("endedAt").isNull());

            // The other history only turns up now.
            assertEquals("CONFLICTING", Fair.outcome(copy.handIn()));
            assertEquals("CLOSING", fair.view().path("phase").asString());
            JsonNode conclusion = fair.view().path("conclusion");
            assertEquals(TestServer.NAME, conclusion.path("by").asString());
            assertEquals(2, conclusion.path("admitted").asInt());
            assertEquals("A", conclusion.path("endedBy").asString());
            assertEquals("CONTRADICTORY", conclusion.path("endedStatus").asString());
            assertTrue(isMarkedAsReopened(fair));
            // It cannot be taken away, nor made to look as if it still held.
            for (String attack : List.of("DELETE FROM conclusion", "UPDATE conclusion SET admitted = 3",
                    "UPDATE conclusion SET ended_at = NULL, ended_by = NULL, ended_status = NULL")) {
                assertThrows(DataAccessException.class, () -> server.sql().sql(attack).update());
            }
            assertEquals("CONTRADICTORY", fair.status());
            List<String> incidents = fair.incidents();
            assertTrue(incidents.contains("DUPLICATE_ADMISSION:lane-1:ticket-146"), () -> "" + incidents);
            assertTrue(incidents.contains("FORKED_JOURNAL:phone-1"));
            assertEquals(3, fair.view().path("report").path("totals").path("admitted").asInt());

            JsonNode twice = organizer.get(
                    fair.path + "/incidents/DUPLICATE_ADMISSION:lane-1:ticket-146").json();
            assertEquals(2, twice.path("evidence").size());
            assertEquals(4, twice.path("evidence").path(0).path("sequence").asInt());
            assertFalse(twice.path("evidence").path(0).path("digest")
                    .equals(twice.path("evidence").path(1).path("digest")));

            // An explanation is kept, and changes nothing about the result.
            fair.ok(organizer.post(fair.path + "/incidents/FORKED_JOURNAL:phone-1/notes",
                    Map.of("text", "Phone A was restored from a backup at noon.")));
            assertEquals("CONTRADICTORY", organizer.post(fair.path + "/conclude", null).reason());
            assertEquals("CONTRADICTORY", fair.status());
            JsonNode notes = organizer.get(fair.path + "/incidents/FORKED_JOURNAL:phone-1").json()
                    .path("history");
            JsonNode note = notes.path(notes.size() - 1);
            assertEquals("NOTE", note.path("what").asString());
            assertEquals(TestServer.NAME, note.path("by").asString());
            assertEquals("Phone A was restored from a backup at noon.", note.path("note").asString());
        }
    }

    private boolean isMarkedAsReopened(Fair fair) throws Exception {
        for (JsonNode event : organizer.get("/v1/events").json()) {
            if (fair.path.endsWith(event.path("id").asString())) {
                return event.path("reopened").asBoolean();
            }
        }
        throw new AssertionError("the event is not listed");
    }

    /**
     * After the end a phone can still turn tickets away. Its report changes nothing about who came in, so
     * the conclusion holds, and the history says that somebody has looked again.
     */
    @Test
    void harmlessEvidenceConfirmsAConclusionAndSaysSo() throws Exception {
        try (Fair fair = played()) {
            fair.closeAll();
            for (int device = 1; device <= 4; device++) {
                fair.phone(device).handIn();
            }
            fair.ok(organizer.post(fair.path + "/conclude", null));
            JsonNode before = fair.view();
            assertEquals("REPEATED", Fair.outcome(fair.phone(A).handIn()));
            assertEquals(before, fair.view());

            assertEquals(Outcome.EVENT_CLOSED, fair.admit(A, 147));
            assertEquals("ACCEPTED", Fair.outcome(fair.phone(A).handIn()));
            JsonNode after = fair.view();
            assertEquals("CONCLUDED", after.path("phase").asString());
            assertEquals(before.path("conclusion"), after.path("conclusion"));
            assertEquals(before.path("report").path("totals"), after.path("report").path("totals"));
            assertEquals(before.path("refused").path("total").asInt() + 1,
                    after.path("refused").path("total").asInt());
            JsonNode history = organizer.get(fair.path + "/history").json();
            JsonNode last = history.path(history.size() - 1);
            assertEquals("CONFIRMED", last.path("what").asString());
            assertEquals("A", last.path("note").asString());
            assertFalse(isMarkedAsReopened(fair));

            // Somebody tries to conclude it once more.
            assertEquals("WRONG_PHASE", organizer.post(fair.path + "/conclude", null).code());
        }
    }

    /** Whichever comes first, a conclusion never stands on evidence that it has not seen. */
    @Test
    void concludingWhileAConflictArrivesNeverLeavesAWrongConclusion() throws Exception {
        for (int round = 0; round < 6; round++) {
            try (Fair fair = new Fair(organizer, directory).open()) {
                Fair.Phone copy = fair.phone(A).copy();
                fair.admit(A, 145);
                copy.admit(146);
                fair.closeAll();
                for (int device = 1; device <= 4; device++) {
                    fair.phone(device).handIn();
                }
                List<EvidenceBatch> conflict = copy.batches();
                AtomicInteger who = new AtomicInteger();
                List<Integer> answers = EventLifecycleTest.atOnce(2, () -> who.getAndIncrement() == 0
                        ? organizer.post(fair.path + "/conclude", null).status()
                        : copy.handIn(conflict).status());
                assertTrue(answers.contains(200));
                JsonNode view = fair.view();
                assertEquals("CLOSING", view.path("phase").asString());
                assertEquals("CONTRADICTORY", view.path("report").path("status").asString());
                assertEquals(answers.contains(204), !view.path("conclusion").isNull());
            }
        }
    }

    /** A phone can report whatever it likes about refused scans. None of it is an admission. */
    @Test
    void refusedScansDecideNothing() throws Exception {
        try (Fair fair = played()) {
            fair.closeAll();
            for (int device = 1; device <= 4; device++) {
                fair.phone(device).handIn();
            }
            JsonNode before = fair.view();
            List<RefusedScan> invented = new ArrayList<>();
            for (RefusedScan.Reason reason : RefusedScan.Reason.values()) {
                for (long ticket : new long[] {145, 146, 147, 499}) {
                    invented.add(new RefusedScan(
                            invented.size() + 1, 1_000, reason, Optional.of(ticket)));
                }
            }
            EvidenceBatch batch = EvidenceBatch.create(fair.manifest, D, List.of(), invented,
                    Optional.empty(), fair.phone(D).signer());
            assertEquals("ACCEPTED", Fair.outcome(fair.phone(D).handIn(List.of(batch))));

            JsonNode after = fair.view();
            for (String part : List.of("lanes", "phase")) {
                assertEquals(before.path(part), after.path(part));
            }
            for (String part : List.of("status", "totals", "incidents", "finishedLanes")) {
                assertEquals(before.path("report").path(part), after.path("report").path(part));
            }
            assertEquals(before.path("refused").path("total").asInt() + invented.size(),
                    after.path("refused").path("total").asInt());
            // Another report under a number that is taken is kept beside it.
            EvidenceBatch other = EvidenceBatch.create(fair.manifest, D, List.of(),
                    List.of(new RefusedScan(1, 2, RefusedScan.Reason.INVALID_TICKET,
                            Optional.empty())),
                    Optional.empty(), fair.phone(D).signer());
            assertEquals("ACCEPTED", Fair.outcome(fair.phone(D).handIn(List.of(other))));
            assertEquals("REPEATED", Fair.outcome(fair.phone(D).handIn(List.of(other))));
        }
    }

    @Test
    void whatDoesNotVerifyIsTurnedAwayAndLeavesATrace() throws Exception {
        try (Fair fair = played(); Fair other = new Fair(organizer, directory).open()) {
            byte[] changed = fair.phone(A).batches().get(0).encoded();
            changed[200] ^= 1;
            JsonNode before = fair.view().path("report");
            Answer answer = organizer.upload(fair.path + "/evidence/files", "image/png",
                    Pictures.png(QrSymbol.of(EvidenceBatch.create(fair.manifest, A, List.of(),
                            List.of(), Optional.empty(), fair.phone(C).signer()).encoded())));
            assertEquals("REJECTED", Fair.outcome(answer));
            assertEquals("BAD_SIGNATURE", answer.json().path("batches").path(0).path("reason").asString());
            assertEquals("WRONG_EVENT", organizer.upload(fair.path + "/evidence/files",
                    "application/octet-stream", splittheline.evidence.EvidenceFile.write(
                            other.phone(A).batches())).json().path("batches").path(0)
                    .path("reason").asString());
            assertEquals("WRONG_CONTENT", organizer.upload(fair.path + "/evidence/files",
                    "application/octet-stream", changed).code());
            assertEquals(before, fair.view().path("report"));

            JsonNode trace = organizer.get(fair.path + "/submissions").json();
            assertEquals("REJECTED", trace.path(0).path("outcome").asString());
            assertEquals("WRONG_EVENT", trace.path(0).path("reason").asString());
            assertTrue(trace.path(0).path("phone").isNull());
        }
    }

    /** Evidence is only ever removed on purpose, when the event is over and its current export was saved. */
    @Test
    void anEventCanBeRemovedOnceItsExportIsSaved() throws Exception {
        try (Fair other = played(); Fair fair = played()) {
            Fair.outcome(other.phone(C).handIn());
            assertEquals("WRONG_PHASE", removal(fair, digest(fair)).code(), "the doors are open");
            fair.closeAll();
            assertEquals("ACCEPTED", Fair.outcome(fair.phone(C).handIn()));
            String early = digest(fair);
            assertEquals(early, digest(fair), "an export only changes with the event");
            assertEquals("ACCEPTED", Fair.outcome(fair.phone(A).handIn()));

            assertEquals("EXPORT_OUT_OF_DATE", removal(fair, early).code());
            assertEquals("INVALID_REQUEST", removal(fair, "").code());
            assertEquals(1, rows("event", fair));

            assertEquals(204, removal(fair, digest(fair)).status());

            for (String table : List.of("event", "phone", "lane", "ticket", "submission", "journal_entry",
                    "final_head", "refused_scan", "conclusion", "incident", "history")) {
                assertEquals(0, rows(table, fair), table);
            }
            assertEquals(404, organizer.get(fair.path).status());
            assertEquals(404, fair.phone(A).handIn().status());
            assertEquals(1, rows("removed_event", fair));
            assertEquals(1, rows("event", other));
            assertTrue(rows("journal_entry", other) > 0);
        }
    }

    private Answer removal(Fair fair, String digest) throws Exception {
        return organizer.post(fair.path + "/removal", Map.of("export", digest));
    }

    private String digest(Fair fair) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(organizer.get(fair.path + "/export").body()));
    }

    private int rows(String table, Fair fair) {
        String column = List.of("event", "removed_event").contains(table) ? "id" : "event_id";
        return server.sql().sql("SELECT count(*) FROM " + table + " WHERE " + column + " = :id")
                .param("id", fair.manifest.eventId()).query(Integer.class).single();
    }

    /** Refused scans can be looked at, and never count as anything else. */
    @Test
    void refusedScansAreKeptApart() throws Exception {
        try (Fair fair = played()) {
            fair.closeAll();
            for (int device = 1; device <= 4; device++) {
                fair.phone(device).handIn();
            }
            JsonNode refused = organizer.get(fair.path + "/refusals").json();
            assertEquals(3, refused.path("total").asInt());
            JsonNode atC = refused.path("scans").path(1);
            assertEquals("C", atC.path("phone").asString());
            assertEquals("WRONG_GROUP", atC.path("reason").asString());
            assertEquals(145, atC.path("ticket").asInt());
            assertEquals("Blue 02", atC.path("lane").asString());
            assertEquals("RECONCILED", fair.status());
            assertEquals(2, fair.view().path("report").path("totals").path("admitted").asInt());
            assertEquals(3, fair.view().path("refused").path("total").asInt());
        }
    }

    /** The same file from several browsers at once counts once. */
    @Test
    void repeatedUploadsAtOnceCountOnce() throws Exception {
        try (Fair fair = played()) {
            List<EvidenceBatch> batches = fair.phone(A).batches();
            int known = 1;
            List<Answer> answers = EventLifecycleTest.atOnce(6, () -> fair.phone(A).handIn(batches));
            assertEquals(1, answers.stream().filter(one -> Fair.outcome(one).equals("ACCEPTED")).count());
            assertEquals(5, answers.stream().filter(one -> Fair.outcome(one).equals("REPEATED")).count());
            assertEquals(batches.get(0).entries().size() - known, answers.stream()
                    .mapToInt(one -> one.json().path("batches").path(0).path("newEntries").asInt()).sum());
        }
    }

    /** A spare that waits cannot close. The page says so and why, and the event stays incomplete. */
    @Test
    void anUnansweredRequestIsSettledByTheLaneAndStillLeavesTheEventIncomplete() throws Exception {
        try (Fair fair = new Fair(organizer, directory).open()) {
            fair.phone(C).run(new Command.Request(Fair.BLUE_02, A));
            for (int device : new int[] {A, B, D}) {
                assertEquals(Outcome.CLOSED, fair.phone(device).run(new Command.Close()).outcome());
            }
            assertEquals(Outcome.REQUEST_OUTSTANDING,
                    fair.phone(C).run(new Command.Close()).outcome());
            fair.ok(organizer.post(fair.path + "/close", null));
            for (int device = 1; device <= 4; device++) {
                fair.phone(device).handIn();
            }
            assertEquals(List.of("NOT_CLOSED:phone-3", "OPEN_REQUEST:phone-3:lane-1"),
                    fair.incidents());
            JsonNode view = fair.view();
            assertEquals("FINISHED", view.path("lanes").path(1).path("state").asString());
            assertEquals(4, view.path("report").path("finishedLanes").asInt());
            assertEquals("Blue 02", view.path("phones").path(2).path("waitingFor").path(0).asString());
            assertEquals("INCOMPLETE", organizer.post(fair.path + "/conclude", null).reason());
        }
    }

    @Test
    void evidenceSurvivesARestartAndCannotBeRewritten() throws Exception {
        try (Fair fair = played()) {
            fair.closeAll();
            for (int device = 1; device <= 4; device++) {
                fair.phone(device).handIn();
            }
            JsonNode before = fair.view();
            server.restart();
            Browser again = server.signedIn();
            JsonNode after = again.get(fair.path).json();
            assertEquals(before, after);
            // Tickets can still be issued from what was stored, so the key file fits.
            assertEquals(200, again.get(fair.path + "/tickets/9.png").status());

            for (String attack : List.of("DELETE FROM journal_entry", "DELETE FROM final_head",
                    "UPDATE journal_entry SET body = '\\x00'", "UPDATE refused_scan SET ticket = 1",
                    "DELETE FROM submission")) {
                assertThrows(DataAccessException.class, () -> server.sql().sql(attack).update());
            }
        }
    }

    @Test
    void theExportHoldsTheEvidenceItself() throws Exception {
        try (Fair fair = played()) {
            fair.closeAll();
            fair.phone(A).handIn();
            Answer export = organizer.get(fair.path + "/export");
            JsonNode journal = export.json().path("journals").path(0);

            assertTrue(export.response().headers().firstValue("Content-Disposition").orElseThrow()
                    .startsWith("attachment"));
            assertEquals(fair.phone(A).journal().size(), journal.path("entries").size());
            assertEquals(1, journal.path("finalHeads").size());
            String text = new String(export.body());
            for (String secret : List.of("issuer_key", "password", TestServer.PASSWORD)) {
                assertFalse(text.contains(secret));
            }
        }
    }
}
