package splittheline.organizer.server;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.nio.file.Path;
import java.security.KeyPair;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import splittheline.core.RecordSigner;
import splittheline.evidence.DeviceProof;
import splittheline.evidence.DeviceProof.Purpose;
import splittheline.organizer.server.Browser.Answer;

/** Who may do what, for people and for phones. */
class AccessTest {
    @TempDir Path directory;

    private final TestServer server = TestServer.get();
    private Browser organizer;

    @BeforeEach
    void signIn() throws Exception {
        organizer = server.signedIn();
    }

    @Test
    void nothingIsShownToSomebodyWhoIsNotSignedIn() throws Exception {
        try (Fair fair = new Fair(organizer, directory).open()) {
            Browser stranger = new Browser(server.port);
            assertEquals(200, stranger.get("/v1/session").status());
            for (String path : List.of("/v1/events", fair.path, fair.path + "/codes/event.png",
                    fair.path + "/tickets/1.png", fair.path + "/export", fair.path + "/incidents")) {
                Answer answer = stranger.get(path);
                assertEquals(401, answer.status(), path);
                assertEquals("NOT_SIGNED_IN", answer.code());
            }
            assertEquals(401, stranger.post(fair.path + "/close", null).status());
        }
    }

    /** Not even whether it exists. */
    @Test
    void anotherOrganizersEventIsNotThere() throws Exception {
        try (Fair fair = new Fair(organizer, directory).open()) {
            Organizers organizers = server.bean(Organizers.class);
            String name = "Other " + System.nanoTime();
            organizers.add(name, TestServer.PASSWORD);
            Browser other = new Browser(server.port);
            assertEquals(204, other.signIn(name, TestServer.PASSWORD).status());

            assertEquals(0, other.get("/v1/events").json().size());
            byte[] file = splittheline.evidence.EvidenceFile.write(fair.phone(1).batches());
            for (Answer answer : List.of(other.get(fair.path), other.get(fair.path + "/export"),
                    other.get(fair.path + "/codes/start.png"), other.get(fair.path + "/tickets/1.png"),
                    other.get(fair.path + "/journals/1"), other.get(fair.path + "/refusals"),
                    other.get(fair.path + "/history"), other.get(fair.path + "/submissions"),
                    other.get(fair.path + "/incidents"), other.post(fair.path + "/close", null),
                    other.post(fair.path + "/conclude", null), other.delete(fair.path),
                    other.put(fair.path, Fair.plan("Mine")),
                    other.upload(fair.path + "/evidence/files", "application/octet-stream", file))) {
                assertEquals(404, answer.status());
                assertEquals("NOT_FOUND", answer.code());
            }
        }
    }

    @Test
    void aRequestWithoutTheTokenIsRefused() throws Exception {
        organizer.sendsToken = false;
        Answer answer = organizer.post("/v1/events", Fair.plan("Forged by another site"));
        assertEquals(403, answer.status());
        assertEquals("NOT_ALLOWED", answer.code());
    }

    @Test
    void theSessionCookieIsKeptFromScriptsAndOtherSites() throws Exception {
        Browser browser = new Browser(server.port);
        List<String> cookies = browser.signIn(TestServer.NAME, TestServer.PASSWORD)
                .response().headers().allValues("Set-Cookie");
        String session = cookies.stream().filter(cookie -> cookie.startsWith("organizer="))
                .findFirst().orElseThrow();
        assertTrue(session.contains("HttpOnly") && session.contains("SameSite=Strict"), session);

        assertEquals(TestServer.NAME, browser.get("/v1/session").json().path("name").asString());
        assertEquals(204, browser.post("/v1/session/end", null).status());
        assertTrue(browser.get("/v1/session").json().path("name").isNull());
        assertEquals(401, browser.get("/v1/events").status());
    }

    @Test
    void guessingIsSlowedDown() throws Exception {
        String name = "Nobody " + System.nanoTime();
        Browser browser = new Browser(server.port);
        for (int i = 0; i < 10; i++) {
            Answer answer = browser.signIn(name, "wrong password " + i);
            assertEquals("WRONG_CREDENTIALS", answer.code());
        }
        assertEquals("TOO_MANY_ATTEMPTS", browser.signIn(name, "wrong again").code());
        assertEquals(204, browser.signIn(TestServer.NAME, TestServer.PASSWORD).status());
    }

    @Test
    void theFirstAccountIsMadeOnce() throws Exception {
        Answer answer = organizer.post("/v1/setup",
                Map.of("code", "AAAA", "name", "Second", "password", "long enough for this"));
        assertEquals("ALREADY_SET_UP", answer.code());
    }

    @Test
    void anOversizedRequestIsNotRead() throws Exception {
        assertEquals(413, organizer.upload("/v1/events", "application/json",
                new byte[17 * 1024 * 1024]).status());
    }

    // Phones

    private static String base64(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private Answer enroll(String code, KeyPair key, KeyPair signedBy) throws Exception {
        byte[] encoded = key.getPublic().getEncoded();
        return new Browser(server.port).post("/v1/enrollments", Map.of("code", code,
                "key", base64(encoded), "proof", base64(DeviceProof.sign(Purpose.PAIRING,
                        Base64.getUrlDecoder().decode(code), encoded,
                        RecordSigner.with(signedBy.getPrivate())))));
    }

    @Test
    void aPairingCodeWorksOnceAndNeedsTheKeyItself() throws Exception {
        try (Fair fair = new Fair(organizer, directory)) {
            String code = pair(fair, 1);
            // A stolen public key is not enough, and the code is used up by the attempt.
            assertEquals("PROOF", enroll(code, fair.key(1), fair.key(2)).reason());
            assertEquals("PAIRING_CODE", enroll(code, fair.key(1), fair.key(1)).reason());

            String next = pair(fair, 1);
            assertEquals(204, enroll(next, fair.key(1), fair.key(1)).status());
            assertEquals("PAIRING_CODE", enroll(next, fair.key(2), fair.key(2)).reason());
            assertTrue(fair.view().path("phones").path(0).path("registered").asBoolean());
        }
    }

    private String pair(Fair fair, int device) throws Exception {
        return organizer.post(fair.path + "/phones/" + device + "/pairing", null)
                .json().path("code").asString();
    }

    private record Signed(int device, String challenge, String proof, byte[] body) {}

    private Signed sign(Fair fair, int device, byte[] body, String path) throws Exception {
        String challenge = new Browser(server.port).post(
                fair.path + "/challenges", Map.of("phone", device)).json().path("challenge").asString();
        return new Signed(device, challenge, base64(DeviceProof.sign(Purpose.REQUEST,
                Base64.getUrlDecoder().decode(challenge),
                DeviceProof.request("POST", path, body), fair.phone(device).signer())), body);
    }

    private Answer send(Fair fair, Signed signed) throws Exception {
        Browser phone = new Browser(server.port);
        HttpRequest.Builder request = phone.request(fair.path + "/evidence")
                .header("Content-Type", "application/octet-stream")
                .header(PhoneController.DEVICE, "" + signed.device())
                .header(PhoneController.CHALLENGE, signed.challenge())
                .header(PhoneController.PROOF, signed.proof())
                .POST(BodyPublishers.ofByteArray(signed.body()));
        return phone.send(request);
    }

    @Test
    void aPhoneHandsInItsJournalWithAFreshProof() throws Exception {
        try (Fair fair = new Fair(organizer, directory).open()) {
            fair.admit(1, 145);
            fair.admit(1, 146);
            String path = fair.path + "/evidence";
            Signed last = sign(fair, 1, fair.phone(1).part(4, 4).encoded(), path);
            Answer gap = send(fair, last);
            assertEquals(200, gap.status(), () -> new String(gap.body()));
            assertEquals(1, gap.json().path("unbrokenTo").asInt());
            assertEquals(2, gap.json().path("missing").path(0).path("first").asInt());
            assertEquals(3, gap.json().path("missing").path(0).path("last").asInt());

            // The very same request again is somebody else's recording of it.
            assertEquals(403, send(fair, last).status());
            Answer rest = send(fair, sign(fair, 1, fair.phone(1).part(2, 3).encoded(), path));
            assertEquals(4, rest.json().path("unbrokenTo").asInt());
            assertEquals(0, rest.json().path("missing").size());
        }
    }

    @Test
    void nobodyCanSpeakForAPhone() throws Exception {
        try (Fair fair = new Fair(organizer, directory).open()) {
            byte[] body = fair.phone(1).part(1, 2).encoded();
            String path = fair.path + "/evidence";
            Signed good = sign(fair, 1, body, path);
            assertEquals(403, send(fair, new Signed(2, good.challenge(), good.proof(), body)).status());
            Signed elsewhere = sign(fair, 1, body, "/v1/events/another/evidence");
            assertEquals(403, send(fair, elsewhere).status());
            Signed changed = sign(fair, 1, body, path);
            assertEquals(403, send(fair, new Signed(1, changed.challenge(), changed.proof(),
                    fair.phone(1).part(1, 1).encoded())).status());
            assertEquals(403, send(fair, new Signed(1, base64(new byte[32]), good.proof(), body)).status());
        }
    }

    @Test
    void aPhoneCanFetchItsEvent() throws Exception {
        try (Fair fair = new Fair(organizer, directory)) {
            fair.seal();
            Browser phone = new Browser(server.port);
            String path = fair.path + "/phone-manifest";
            String challenge = phone.post(fair.path + "/challenges", Map.of("phone", 3))
                    .json().path("challenge").asString();
            byte[] proof = DeviceProof.sign(Purpose.REQUEST, Base64.getUrlDecoder().decode(challenge),
                    DeviceProof.request("GET", path, new byte[0]),
                    RecordSigner.with(fair.key(3).getPrivate()));
            Answer answer = phone.send(phone.request(path).header(PhoneController.DEVICE, "3")
                    .header(PhoneController.CHALLENGE, challenge)
                    .header(PhoneController.PROOF, base64(proof)).GET());
            assertArrayEquals(fair.picture("/codes/event.png"), answer.body());
            assertFalse(phone.get(path).status() == 200);
        }
    }
}
