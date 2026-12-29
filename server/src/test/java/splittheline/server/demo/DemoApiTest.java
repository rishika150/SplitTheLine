package splittheline.server.demo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static splittheline.server.demo.Browser.on;
import static splittheline.server.demo.Browser.scan;

import java.net.http.HttpClient;
import java.net.http.HttpRequest.BodyPublishers;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import splittheline.server.demo.Browser.Answer;
import tools.jackson.databind.JsonNode;

/** What a browser can and cannot do, over real HTTP. */
class DemoApiTest extends DemoServerTest {
    @Test
    void theWholeStoryCanBePlayed() throws Exception {
        String run = browser.create("GUIDED");
        for (int milestone = 1; milestone <= 9; milestone++) {
            Answer answer = browser.advance(run);
            assertEquals(200, answer.status(), answer.body());
            assertEquals(milestone, answer.json().path("run").path("milestone").asInt());
        }
        JsonNode end = browser.get(run + "/views/observer").json();
        assertEquals("{\"admitted\":2,\"duplicateAdmissions\":0,\"rejected\":4,\"failed\":0,"
                + "\"transfers\":1}", end.path("totals").toString());
        assertEquals("COMPLETED", end.path("guide").path("status").asString());
        assertEquals("VERIFIED", end.path("monitor").path("status").asString());
        assertTrue(end.path("server").path("coverage").path("complete").asBoolean());
        assertEquals(31, browser.get(run + "/steps").json().path("steps").size());
        assertEquals(52, browser.get(run + "/trace").json().path("events").size());
        assertEquals(2, browser.get(run + "/trace?after=50").json().path("events").size());
        assertTrue(browser.post(run + "/replay", null).json().path("equivalent").asBoolean());
        assertEquals("WRONG_RUN_STATE", browser.advance(run).code());
    }

    /** The body itself is looked at, because hiding something in the page would not be enough. */
    @Test
    void aPerspectiveContainsNothingThatItsOwnerDoesNotKnow() throws Exception {
        String run = browser.create("GUIDED");
        for (int milestone = 1; milestone <= 5; milestone++) {
            browser.advance(run);
        }
        String a = browser.get(run + "/views/A").body();
        String server = browser.get(run + "/views/server").body();
        String observer = browser.get(run + "/views/observer").body();
        assertTrue(observer.contains("MISSED") && observer.contains("Receipt lost"));
        for (String hidden : List.of("MISSED", "DROPPED", "RECEIPT", "IMPORTED", "monitor",
                "rejected", "totals", "Receipt lost", "guide", "\"m1\"", "\"m2\"")) {
            assertFalse(a.contains(hidden), hidden + " in A's view");
            assertFalse(server.contains(hidden), hidden + " in the server's view");
        }
        assertFalse(server.contains("145"));

        // Milestones 6 and 7 let 146 in at E, among other things. A restart is all that A notices.
        browser.advance(run);
        String unchanged = browser.get(run + "/views/A").body();
        assertEquals(a.replace("\"step\":10,\"name\"", ""),
                unchanged.replace("\"step\":11,\"name\"", ""));
        browser.advance(run);
        JsonNode later = browser.get(run + "/views/A").json();
        assertEquals("[]", later.path("others").path(3).path("known").toString());
        assertEquals("[145]", later.path("groups").path(1).path("usedTickets").toString());
        String trace = browser.get(run + "/trace?perspective=A").body();
        assertFalse(trace.contains("ALREADY_IMPORTED") || trace.contains("DROPPED"), trace);
        assertEquals(server.replace("\"step\":10,", ""),
                browser.get(run + "/views/server").body().replace("\"step\":16,", ""));
        // Looking back shows what was known then.
        assertEquals(a, browser.get(run + "/views/A?step=10").body());
    }

    @Test
    void aRefusedScanIsAnOrdinaryResult() throws Exception {
        String run = browser.create("SANDBOX");
        Answer refused = browser.command(run, scan("B", 145));

        assertEquals(200, refused.status());
        JsonNode event = refused.json().path("events").path(0);
        assertEquals("SCAN_REJECTED", event.path("kind").asString());
        assertEquals("WRONG_GROUP", event.path("outcome").asString());
        assertEquals("Blue 02", event.path("group").asString());
        assertTrue(event.path("journalSequence").isNull());
        assertEquals(1, browser.get(run + "/views/observer").json().path("rejected").size());
    }

    @Test
    void aRepeatedRequestGetsTheSameAnswer() throws Exception {
        String run = browser.create("SANDBOX");
        Answer first = browser.command(run, "scan-first", 1, scan("A", 145));
        browser.command(run, scan("A", 146));

        Answer again = browser.command(run, "scan-first", 1, scan("A", 145));

        assertEquals(200, again.status());
        assertEquals(first.body(), again.body());
        assertEquals(3, browser.step(run));
        Answer other = browser.command(run, "scan-first", 1, scan("A", 147));
        assertEquals(409, other.status());
        assertEquals("COMMAND_ID_CONFLICT", other.code());
        Answer stale = browser.command(run, "scan-later", 1, scan("A", 147));
        assertEquals(409, stale.status());
        assertEquals("STALE_COMMAND", stale.code());
    }

    @Test
    void tabsOfOneBrowserTakeTurns() throws Exception {
        String run = browser.create("SANDBOX");
        ExecutorService tabs = Executors.newFixedThreadPool(8);
        try {
            for (int round = 0; round < 5; round++) {
                int step = browser.step(run);
                List<Callable<String>> sends = new ArrayList<>();
                for (int tab = 0; tab < 8; tab++) {
                    String id = "round-" + round + "-tab-" + tab;
                    String action = scan("A", 1 + 8L * round + tab);
                    sends.add(() -> {
                        Answer answer = browser.command(run, id, step, action);
                        return answer.status() == 200 ? "OK" : answer.code();
                    });
                }
                List<String> answers = new ArrayList<>();
                for (Future<String> answer : tabs.invokeAll(sends)) {
                    answers.add(answer.get());
                }
                assertEquals(1, answers.stream().filter("OK"::equals).count(), answers.toString());
                assertEquals(7, answers.stream().filter("STALE_COMMAND"::equals).count());
            }
        } finally {
            tabs.shutdownNow();
        }
        assertEquals(5, browser.get(run + "/views/observer").json()
                .path("totals").path("admitted").asInt());
    }

    @Test
    void anotherBrowserGetsNothing() throws Exception {
        String run = browser.create("SANDBOX");
        String own = browser.create("SANDBOX");
        for (Browser stranger : List.of(new Browser(port), withRunOfItsOwn())) {
            for (Answer answer : List.of(stranger.get(run), stranger.get(run + "/views/observer"),
                    stranger.get(run + "/views/A"), stranger.get(run + "/trace"),
                    stranger.get(run + "/steps"), stranger.get(run + "/actions"),
                    stranger.command(run, "intruder", 1, scan("A", 145)),
                    stranger.post(run + "/reset", null), stranger.post(run + "/replay", null),
                    stranger.post("", "{\"mode\":\"SANDBOX\",\"from\":{\"run\":\""
                            + run.substring(1) + "\",\"step\":1}}"),
                    stranger.delete(run))) {
                assertEquals(403, answer.status(), answer.body());
                assertEquals("RUN_ACCESS_DENIED", answer.code());
            }
        }
        assertEquals(1, browser.step(run));
        assertEquals(1, browser.step(own));
    }

    private Browser withRunOfItsOwn() throws Exception {
        Browser other = new Browser(port);
        other.create("SANDBOX");
        return other;
    }

    @Test
    void theCookieIsOnlyForThisApi() throws Exception {
        Answer created = browser.post("", "{\"mode\":\"SANDBOX\"}");
        String cookie = created.response().headers().firstValue("Set-Cookie").orElseThrow();
        assertTrue(cookie.matches("demo-session=[A-Za-z0-9_-]{43}; Path=/v1/demo/runs; HttpOnly;"
                + " SameSite=Strict"), cookie);
        assertTrue(browser.post("", "{\"mode\":\"SANDBOX\"}").response().headers()
                .firstValue("Set-Cookie").isEmpty(), "the cookie is kept");
        assertTrue(new Browser(port).get("/x").response().headers()
                .firstValue("Set-Cookie").isEmpty(), "looking around gives no cookie");
        assertEquals("no-store",
                created.response().headers().firstValue("Cache-Control").orElseThrow());
    }

    @Test
    void idleRunsExpire() throws Exception {
        String run = browser.create("SANDBOX");
        int before = directories().size();
        clock.advance(Duration.ofMinutes(20));

        Answer late = browser.get(run);

        assertEquals(410, late.status());
        assertEquals("RUN_EXPIRED", late.code());
        assertEquals(before - 1, directories().size());
        assertEquals("RUN_EXPIRED", browser.command(run, "too-late", 1, scan("A", 1)).code());
    }

    @Test
    void runsCanBeResetAndDisposedOf() throws Exception {
        String run = browser.create("GUIDED");
        browser.advance(run);

        Answer reset = browser.post(run + "/reset", null);

        assertEquals(201, reset.status());
        String fresh = "/" + reset.json().path("id").asString();
        assertNotEquals(run, fresh);
        assertEquals(0, browser.step(fresh));
        assertEquals("UNKNOWN_RUN", browser.get(run).code());
        assertEquals(204, browser.delete(fresh).status());
        assertEquals(404, browser.get(fresh).status());
        assertEquals("UNKNOWN_RUN", browser.delete(fresh).code());
    }

    @Test
    void aSandboxCanStartWhereAStoryWas() throws Exception {
        String story = browser.create("GUIDED");
        for (int milestone = 1; milestone <= 5; milestone++) {
            browser.advance(story);
        }
        Answer branch = browser.post("", "{\"mode\":\"SANDBOX\",\"from\":{\"run\":\""
                + story.substring(1) + "\",\"step\":10}}");
        assertEquals(201, branch.status(), branch.body());
        String own = "/" + branch.json().path("id").asString();

        assertEquals("TRANSFER_PENDING", browser.command(own, scan("A", 146)).json()
                .path("events").path(0).path("outcome").asString());
        assertEquals("ADMITTED", browser.command(own, scan("E", 146)).json()
                .path("events").path(0).path("outcome").asString());
        assertEquals(10, browser.step(story));
        assertEquals("INVALID_REQUEST", browser.post("", "{\"mode\":\"GUIDED\",\"from\":{\"run\":\""
                + story.substring(1) + "\",\"step\":10}}").code());
    }

    @Test
    void aRequestForARunCanBeRepeated() throws Exception {
        String create = "{\"mode\":\"GUIDED\",\"commandId\":\"request-1\"}";
        Answer first = browser.post("", create);
        assertEquals(201, first.status(), first.body());
        String story = first.json().path("id").asString();
        assertEquals(story, browser.post("", create).json().path("id").asString());
        browser.advance("/" + story);

        String branch = "{\"mode\":\"SANDBOX\",\"commandId\":\"request-2\",\"from\":{\"run\":\""
                + story + "\",\"step\":3}}";
        String copy = browser.post("", branch).json().path("id").asString();
        assertEquals(copy, browser.post("", branch).json().path("id").asString());

        String reset = "{\"commandId\":\"request-3\"}";
        String fresh = browser.post("/" + copy + "/reset", reset).json().path("id").asString();
        assertEquals(fresh,
                browser.post("/" + copy + "/reset", reset).json().path("id").asString());

        expect(409, "COMMAND_ID_CONFLICT",
                browser.post("", create.replace("GUIDED", "SANDBOX")));
        expect(400, "INVALID_REQUEST", browser.post("", create.replace("request-1", "a b")));
        expect(400, "INVALID_REQUEST",
                browser.post("/" + fresh + "/reset", reset.replace("request-3", "short")));
        // Six requests for runs, and two runs. There is still a place for a third one.
        browser.create("SANDBOX");
        expect(429, "LIMIT_REACHED", browser.post("", "{\"mode\":\"SANDBOX\"}"));
    }

    @Test
    void aCopyStartsAgainWhereItWasMade() throws Exception {
        String story = browser.create("GUIDED");
        browser.advance(story);
        Answer copied = browser.post("", "{\"mode\":\"SANDBOX\",\"from\":{\"run\":\""
                + story.substring(1) + "\",\"step\":3}}");
        assertEquals("{\"run\":\"" + story.substring(1) + "\",\"step\":3}",
                copied.json().path("origin").toString());
        String copy = "/" + copied.json().path("id").asString();
        browser.command(copy, scan("A", 145));
        browser.delete(story);

        Answer again = browser.post(copy + "/reset", null);

        assertEquals(201, again.status(), again.body());
        assertEquals(3, again.json().path("step").asInt());
        assertEquals(1, browser.get("").json().path("runs").size());
        assertEquals(again.json().path("id"), browser.get("").json().path("runs").path(0).path("id"));
        assertEquals("{\"runs\":[]}", new Browser(port).get("").body());
    }

    /** Neither the number of a step nor a message's ID, which counts what others have sent. */
    @Test
    void noOtherPerspectiveHasNumbersThatCountForEverybody() throws Exception {
        String run = browser.create("SANDBOX");
        for (String action : List.of(
                "{\"type\":\"REQUEST_TRANSFER\",\"scanner\":\"E\",\"group\":\"Blue 02\",\"from\":\"A\"}",
                "{\"type\":\"DELIVER\",\"message\":\"m1\"}",
                "{\"type\":\"COMMIT_TRANSFER\",\"scanner\":\"A\",\"message\":\"m1\"}",
                "{\"type\":\"DELIVER\",\"message\":\"m2\"}", on("UPLOAD", "B"))) {
            assertEquals(200, browser.command(run, action).status());
        }
        for (String path : List.of("/views/A", "/views/E", "/views/server", "/trace?perspective=A",
                "/trace?perspective=server")) {
            String body = browser.get(run + path).body();
            assertFalse(body.contains("tep\""), path + " " + body);
            assertFalse(body.matches(".*\"m[0-9]+\".*"), path + " " + body);
        }
        assertEquals(2, browser.get(run + "/views/E?since=4").json().path("recent").asInt(),
                "it took the group over and made a receipt");
    }

    /** A client names one of the prepared records. There is no way to bring one along. */
    @Test
    void onlyPreparedForgeriesCanBeShown() throws Exception {
        String run = browser.create("SANDBOX");
        String show = "{\"type\":\"SHOW_FORGED\",\"scanner\":\"A\",\"forgery\":\"TICKET_HOMEMADE\","
                + "\"ticket\":145}";
        Answer refused = browser.command(run, show);
        assertEquals(200, refused.status(), refused.body());
        assertEquals("INVALID_TICKET",
                refused.json().path("events").path(1).path("outcome").asString());
        assertEquals("BAD_SIGNATURE",
                refused.json().path("events").path(1).path("reason").asString());
        assertEquals("ADMITTED", browser.command(run, scan("A", 145)).json()
                .path("events").path(0).path("outcome").asString(), "the genuine one still works");

        for (String wrong : List.of(show.replace("TICKET_HOMEMADE", "MY_OWN"),
                show.replace("145", "1001"), show.replace("145", "\"AQEB\""),
                show.replace("}", ",\"group\":\"Blue 02\"}"),
                show.replace("}", ",\"message\":\"AQEB\"}"),
                show.replace("TICKET_HOMEMADE", "GRANT_OTHER_EVENT"))) {
            expect(400, "INVALID_REQUEST", browser.command(run, wrong));
        }
        expect(409, "ACTION_NOT_POSSIBLE", browser.command(run, "{\"type\":\"SHOW_FORGED\","
                + "\"scanner\":\"E\",\"forgery\":\"GRANT_CHANGED_TICKETS\",\"group\":\"Blue 02\"}"));
        expect(403, "RUN_ACCESS_DENIED", withRunOfItsOwn().get(run + "/records"));
        expect(400, "INVALID_REQUEST", browser.get(run + "/records?perspective=Z"));
    }

    @Test
    void aSessionHasOnlySoManyRuns() throws Exception {
        for (int i = 0; i < 3; i++) {
            browser.create("SANDBOX");
        }
        Answer fourth = browser.post("", "{\"mode\":\"SANDBOX\"}");
        assertEquals(429, fourth.status());
        assertEquals("LIMIT_REACHED", fourth.code());
        assertEquals("TOO_MANY_RUNS_IN_SESSION", fourth.json().path("reason").asString());
    }

    @Test
    void impossibleAndMeaninglessCommandsAreToldApart() throws Exception {
        String run = browser.create("SANDBOX");
        String story = browser.create("GUIDED");
        expect(409, "ACTION_NOT_POSSIBLE", browser.command(run, on("POWER_ON", "A")));
        expect(409, "WRONG_RUN_STATE", browser.command(story, scan("A", 145)));
        expect(409, "WRONG_RUN_STATE", browser.advance(run));
        expect(400, "UNSUPPORTED_OPERATION", browser.command(run, on("OPEN_EVENT", "A")));
        expect(400, "UNSUPPORTED_OPERATION", browser.command(run, on("RUN_SQL", "A")));
        for (String action : List.of("null", "{}", scan("G", 1), scan("A", 1_001), scan("A", -1),
                "{\"type\":\"SCAN\",\"scanner\":\"A\",\"ticket\":\"145\"}",
                "{\"type\":\"SCAN\",\"scanner\":\"A\",\"ticket\":1.5}",
                "{\"type\":\"SCAN\",\"scanner\":\"A\",\"ticket\":1,\"path\":\"/etc\"}",
                "{\"type\":\"DELIVER\",\"message\":\"m1\",\"bytes\":\"AA==\"}",
                "{\"type\":\"RESTART\",\"scanner\":\"A\",\"ticket\":1}")) {
            expect(400, "INVALID_REQUEST", browser.command(run, action));
        }
        expect(400, "INVALID_REQUEST", browser.command(run, "short", 1, scan("A", 1)));
        expect(400, "INVALID_REQUEST", browser.command(run, "no spaces allowed", 1, scan("A", 1)));
        expect(400, "INVALID_REQUEST", browser.post(run + "/commands", "{\"commandId\":\"abcdefgh\"}"));
        expect(400, "INVALID_REQUEST", browser.post("", "{\"mode\":\"ADMIN\"}"));
        expect(400, "INVALID_REQUEST", browser.post("", "[]"));
        expect(400, "INVALID_REQUEST", browser.get(run + "/views/Z"));
        expect(404, "UNKNOWN_RUN", browser.get("/00000000-0000-0000-0000-000000000000"));
        assertEquals(1, browser.step(run), "none of this was carried out");
    }

    @Test
    void unusualRequestsAreTurnedAway() throws Exception {
        String large = "{\"mode\":\"" + "x".repeat((int) settings.largestRequest().toBytes()) + "\"}";
        expect(413, "REQUEST_TOO_LARGE", browser.post("", large));
        expect(411, "INVALID_REQUEST", browser.send(browser.request("")
                .header("Content-Type", "application/json")
                .version(HttpClient.Version.HTTP_1_1)
                .POST(Browser.unmeasured("{\"mode\":\"SANDBOX\"}"))));
        expect(415, "INVALID_REQUEST", browser.send(browser.request("")
                .header("Content-Type", "text/plain")
                .POST(BodyPublishers.ofString("{\"mode\":\"SANDBOX\"}"))));
        for (String site : List.of("cross-site", "same-site")) {
            expect(403, "CROSS_SITE_REQUEST", browser.send(browser.request("")
                    .header("Content-Type", "application/json").header("Sec-Fetch-Site", site)
                    .POST(BodyPublishers.ofString("{\"mode\":\"SANDBOX\"}"))));
        }
        assertEquals(201, browser.send(browser.request("")
                .header("Content-Type", "application/json")
                .header("Sec-Fetch-Site", "same-origin")
                .POST(BodyPublishers.ofString("{\"mode\":\"SANDBOX\"}"))).status());
        expect(405, "UNSUPPORTED_OPERATION", browser.send(browser.request("")
                .PUT(BodyPublishers.ofString("{}"))));
        expect(404, "NOT_FOUND", browser.get("/a/b/c/d"));
    }

    /** The approved defaults, as the server reads them from its own file. */
    @Test
    void theLimitsAreTheAgreedOnes() {
        assertEquals(40, settings.runs());
        assertEquals(3, settings.runsPerSession());
        assertEquals(60, settings.creationsPerMinute());
        assertEquals(300, settings.steps());
        assertEquals(Duration.ofMinutes(20), settings.idle());
        assertEquals(Duration.ofMinutes(2), settings.idleWhenFull());
        assertEquals(4_096, settings.largestRequest().toBytes());
    }

    @Test
    void onlyTheStorysOwnBatteriesAreGiven() throws Exception {
        String run = browser.create("GUIDED");
        JsonNode scanners = browser.get(run + "/views/observer").json().path("scanners");
        List<String> batteries = new ArrayList<>();
        scanners.forEach(scanner -> batteries.add(scanner.path("simulatedBattery").toString()));
        assertEquals(List.of("2", "null", "null", "null", "86", "null"), batteries);
        assertEquals("86", browser.get(run + "/views/E").json()
                .path("simulatedBattery").toString());
        assertFalse(browser.get(run + "/views/server").body().contains("attery"));
    }

    private static void expect(int status, String code, Answer answer) {
        assertEquals(status, answer.status(), answer.body());
        assertEquals(code, answer.code());
        assertEquals(3, answer.json().size());
        for (String inside : List.of("Exception", "splittheline", "java.", ".db", "SQL")) {
            assertFalse(answer.body().contains(inside), answer.body());
        }
    }

    /** What watches the server learns that it works, and nothing else. No answer is a page. */
    @Test
    void healthSaysOnlyThatItWorks() throws Exception {
        Browser.Answer health = new Browser(port).at("/health");
        assertEquals(200, health.status());
        assertEquals("{\"status\":\"UP\"}", health.body());
        assertEquals("default-src 'none'; frame-ancestors 'none'",
                health.response().headers().firstValue("Content-Security-Policy").orElseThrow());
    }
}
