package splittheline.organizer.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.server.PathContainer;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import splittheline.evidence.EvidenceFile;
import splittheline.organizer.server.Browser.Answer;

/**
 * Asks the server which addresses it has, so that one that is added later cannot be forgotten here. What
 * belongs to somebody else must look exactly like what does not exist.
 */
class IsolationTest {
    @TempDir Path directory;

    private final TestServer server = TestServer.get();
    private Browser organizer;

    private record Address(String method, String path) {
        String of(UUID event) {
            return path.replace("{id}", event.toString()).replace("{device}", "1")
                    .replace("{number}", "1").replace("{key}", "NO_JOURNAL:phone-1");
        }
    }

    @BeforeEach
    void signIn() throws Exception {
        organizer = server.signedIn();
    }

    /** Everything about one event that people can ask for. Phones have rules of their own. */
    private List<Address> addresses() {
        List<Address> found = new ArrayList<>();
        server.bean(RequestMappingHandlerMapping.class).getHandlerMethods().forEach((info, method) -> {
            if (method.getBeanType() == EventController.class) {
                info.getPathPatternsCondition().getPatternValues().stream()
                        .filter(path -> path.contains("{id}"))
                        .forEach(path -> info.getMethodsCondition().getMethods()
                                .forEach(verb -> found.add(new Address(verb.name(), path))));
            }
        });
        return found;
    }

    private static Answer ask(Browser browser, Address address, UUID event) throws Exception {
        // Something that each of them could take, so that a refusal is about the event.
        boolean isRaw = address.path().endsWith("/files") || address.path().endsWith("/{device}");
        byte[] body = isRaw ? new byte[] {1} : address.method().equals("PUT")
                ? Browser.JSON.writeValueAsBytes(Fair.plan("Not mine"))
                : address.path().endsWith("/notes") ? "{\"text\":\"x\"}".getBytes()
                : address.path().endsWith("/removal")
                        ? ("{\"export\":\"" + "0".repeat(64) + "\"}").getBytes()
                : "{\"without\":[]}".getBytes();
        HttpRequest.Builder request = browser.request(address.of(event))
                .header("Content-Type", isRaw ? "application/octet-stream" : "application/json")
                .method(address.method(), address.method().equals("GET")
                        ? BodyPublishers.noBody() : BodyPublishers.ofByteArray(body));
        return browser.send(request);
    }

    private Browser somebodyElse() throws Exception {
        String name = "Somebody " + UUID.randomUUID();
        server.bean(Organizers.class).add(name, TestServer.PASSWORD);
        Browser browser = new Browser(server.port);
        assertEquals(204, browser.signIn(name, TestServer.PASSWORD).status());
        return browser;
    }

    @Test
    void everyAddressKeepsOneOrganizersEventFromAnother() throws Exception {
        List<Address> addresses = addresses();
        assertTrue(addresses.size() >= 24, () -> "" + addresses);
        try (Fair sealed = new Fair(organizer, directory).open();
                Fair draft = new Fair(organizer, directory)) {
            Browser other = somebodyElse();
            Browser stranger = new Browser(server.port);
            stranger.get("/v1/session");
            UUID draftId = UUID.fromString(draft.path.substring("/v1/events/".length()));
            for (Address address : addresses) {
                Answer unknown = ask(other, address, UUID.randomUUID());
                assertEquals(404, unknown.status(), address.toString());
                for (UUID event : List.of(sealed.manifest.eventId(), draftId)) {
                    Answer foreign = ask(other, address, event);
                    assertEquals(404, foreign.status(), address.toString());
                    assertEquals(new String(unknown.body()), new String(foreign.body()));
                    assertEquals(401, ask(stranger, address, event).status(), address.toString());
                }
            }
            // Nothing has happened to either of them.
            assertEquals("OPEN", sealed.view().path("phase").asString());
            assertEquals("DRAFT", draft.view().path("phase").asString());
            assertEquals("Test fair", draft.view().path("name").asString());
        }
    }

    /** No address may be open by accident. These are, on purpose, and each asks for something else. */
    @Test
    void whatNeedsNoSignInIsKnown() throws Exception {
        List<String> open = new ArrayList<>();
        Browser stranger = new Browser(server.port);
        // With a token, so that nothing is refused only because it is missing.
        stranger.get("/v1/session");
        server.bean(RequestMappingHandlerMapping.class).getHandlerMethods().forEach((info, method) ->
                info.getPathPatternsCondition().getPatterns().forEach(pattern -> {
                    String path = pattern.getPatternString().replace("{id}", UUID.randomUUID().toString())
                            .replace("{device}", "1").replace("{number}", "1").replace("{key}", "x");
                    assertTrue(pattern.matches(PathContainer.parsePath(path)));
                    info.getMethodsCondition().getMethods().forEach(verb -> {
                        try {
                            Answer answer = stranger.send(stranger.request(path)
                                    .header("Content-Type", "application/json")
                                    .method(verb.name(), BodyPublishers.ofString("{}")));
                            if (answer.status() != 401 && answer.status() != 403) {
                                open.add(verb + " " + pattern.getPatternString());
                            }
                        } catch (Exception e) {
                            throw new IllegalStateException(e);
                        }
                    });
                }));
        assertEquals(List.of("GET /health", "GET /v1/events/{id}/phone-manifest", "GET /v1/session",
                "POST /v1/enrollments", "POST /v1/events/{id}/challenges",
                "POST /v1/events/{id}/evidence", "POST /v1/setup"), open.stream().sorted().toList());
    }

    /** One person has two events. What belongs to one of them is not there in the other. */
    @Test
    void eventsOfOnePersonDoNotMix() throws Exception {
        try (Fair one = new Fair(organizer, directory).open();
                Fair two = new Fair(organizer, directory).open()) {
            one.closeAll();
            assertEquals(200, organizer.get(one.path + "/incidents/NOT_CLOSED:phone-1").status());
            assertEquals(404, organizer.get(two.path + "/incidents/NOT_CLOSED:phone-1").status());
            Answer moved = organizer.upload(two.path + "/evidence/files", "application/octet-stream",
                    EvidenceFile.write(one.phone(1).batches()));
            assertEquals("REJECTED", Fair.outcome(moved));
            assertEquals(0, two.view().path("report").path("totals").path("admitted").asInt());
        }
    }

    // Sessions

    @Test
    void aSessionEndsWhenSomebodySignsOut() throws Exception {
        Browser browser = new Browser(server.port);
        browser.signIn(TestServer.NAME, TestServer.PASSWORD);
        String session = browser.cookie("organizer");
        assertEquals(200, browser.get("/v1/events").status());
        assertEquals(204, browser.post("/v1/session/end", null).status());

        // Somebody has kept a copy of the cookie.
        Browser copy = new Browser(server.port);
        assertEquals(401, copy.send(copy.request("/v1/events")
                .header("Cookie", "organizer=" + session).GET()).status());
    }

    /** A cookie that somebody has planted before the sign-in is worth nothing after it. */
    @Test
    void signingInStartsAnotherSession() throws Exception {
        Browser browser = new Browser(server.port);
        browser.signIn(TestServer.NAME, "not the password");
        String before = browser.cookie("organizer");
        browser.signIn(TestServer.NAME, TestServer.PASSWORD);
        String after = browser.cookie("organizer");
        assertFalse(after == null || after.isEmpty());
        assertNotEquals(before, after);
        String first = after;
        browser.signIn(TestServer.NAME, TestServer.PASSWORD);
        assertNotEquals(first, browser.cookie("organizer"));
        Browser planted = new Browser(server.port);
        assertEquals(401, planted.send(planted.request("/v1/events")
                .header("Cookie", "organizer=" + first).GET()).status());
    }

    @Test
    void twoPeopleInTwoBrowsersStayApart() throws Exception {
        try (Fair fair = new Fair(organizer, directory)) {
            Browser other = somebodyElse();
            assertNotEquals(organizer.get("/v1/session").json().path("name"),
                    other.get("/v1/session").json().path("name"));
            assertEquals(404, other.get(fair.path).status());
            assertEquals(200, organizer.get(fair.path).status());
            other.post("/v1/session/end", null);
            assertEquals(200, organizer.get(fair.path).status());
        }
    }

    @Test
    void sessionsAreGivenUpAfterAnHour() {
        assertEquals("60m", server.context.getEnvironment()
                .getProperty("server.servlet.session.timeout"));
    }
}
