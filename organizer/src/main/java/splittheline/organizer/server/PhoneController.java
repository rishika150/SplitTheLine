package splittheline.organizer.server;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.security.PublicKey;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import splittheline.evidence.DeviceProof;
import splittheline.evidence.DeviceProof.Purpose;
import splittheline.evidence.EvidenceException;
import splittheline.organizer.server.Events.Event;
import splittheline.organizer.server.Intake.Channel;
import splittheline.organizer.server.Refusal.Code;
import splittheline.reconciliation.Report;
import splittheline.reconciliation.Reconciliation;

/**
 * For phones that can reach this server. The scanner app cannot, because it has no permission to use a
 * network. Every request is signed with the phone's key, together with a challenge that is used once.
 */
@RestController
class PhoneController {
    static final String DEVICE = "Phone";
    static final String CHALLENGE = "Phone-Challenge";
    static final String PROOF = "Phone-Proof";

    private final Events events;
    private final Intake intake;
    private final Challenges challenges;
    private final Attempts attempts;
    private final OrganizerSettings settings;

    PhoneController(Events events, Intake intake, Challenges challenges, Attempts attempts,
            OrganizerSettings settings) {
        this.events = events;
        this.intake = intake;
        this.challenges = challenges;
        this.attempts = attempts;
        this.settings = settings;
    }

    /** @param key the phone's public key, base64url like the others */
    record Enrollment(String code, String key, String proof) {}

    record ChallengeRequest(int phone) {}

    record Challenge(String challenge) {}

    /**
     * @param unbrokenTo everything up to here is known, so the phone can go on after it
     * @param missing what it should send again
     */
    record Receipt(List<Intake.Result> batches, long unbrokenTo, List<Report.Range> missing) {}

    @PostMapping("/v1/enrollments")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void enroll(@RequestBody Enrollment enrollment, HttpServletRequest request) {
        String who = "pairing " + request.getRemoteAddr();
        attempts.require(who);
        byte[] code = bytes(enrollment.code());
        Challenges.Use use = challenges.take(code).filter(one -> one.what().equals("pairing"))
                .orElseThrow(() -> {
                    attempts.failed(who);
                    return new Refusal(Code.NOT_ALLOWED, "PAIRING_CODE",
                            "the pairing code is wrong, used or too old");
                });
        byte[] encoded = bytes(enrollment.key());
        PublicKey key = Events.key(encoded);
        try {
            DeviceProof.verify(Purpose.PAIRING, code, encoded, key, bytes(enrollment.proof()));
        } catch (EvidenceException e) {
            throw new Refusal(Code.NOT_ALLOWED, "PROOF", "the phone has not shown that it has this key");
        }
        events.registerPaired(UUID.fromString(use.event()), use.device(), encoded);
    }

    @PostMapping("/v1/events/{id}/challenges")
    Challenge challenge(@PathVariable UUID id, @RequestBody ChallengeRequest body) {
        // The same answer for every event and phone, so that nobody can find out which of them exist.
        return new Challenge(Base64.getUrlEncoder().withoutPadding().encodeToString(challenges.give(
                new Challenges.Use("request", id.toString(), body.phone()),
                settings.challengeLifetime())));
    }

    @GetMapping(value = "/v1/events/{id}/phone-manifest",
            produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    byte[] manifest(@PathVariable UUID id, @RequestHeader(DEVICE) int device,
            @RequestHeader(CHALLENGE) String challenge, @RequestHeader(PROOF) String proof,
            HttpServletRequest request) {
        authenticate(id, device, challenge, proof, request, new byte[0]);
        return events.signedManifest(id);
    }

    @PostMapping(value = "/v1/events/{id}/evidence",
            consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    Receipt take(@PathVariable UUID id, @RequestHeader(DEVICE) int device,
            @RequestHeader(CHALLENGE) String challenge, @RequestHeader(PROOF) String proof,
            HttpServletRequest request) throws IOException {
        byte[] body = request.getInputStream().readAllBytes();
        Event event = authenticate(id, device, challenge, proof, request, body);
        List<Intake.Result> results = intake.take(id, Channel.PHONE, List.of(body));
        Report.Device reported = Reconciliation.journal(event.manifest(), device,
                intake.evidence(id, device));
        return new Receipt(results, reported.unbrokenTo(), reported.missing());
    }

    private Event authenticate(UUID id, int device, String challenge, String proof,
            HttpServletRequest request, byte[] body) {
        Refusal refusal = new Refusal(Code.NOT_ALLOWED, "PROOF", "the phone has not shown who it is");
        Challenges.Use expected = new Challenges.Use("request", id.toString(), device);
        byte[] taken = bytes(challenge);
        challenges.take(taken).filter(expected::equals).orElseThrow(() -> refusal);
        Event event = events.findSealed(id).orElseThrow(() -> refusal);
        PublicKey key = event.manifest().keyOf(device);
        if (key == null) {
            throw refusal;
        }
        try {
            DeviceProof.verify(Purpose.REQUEST, taken,
                    DeviceProof.request(request.getMethod(), request.getRequestURI(), body), key,
                    bytes(proof));
        } catch (EvidenceException e) {
            throw refusal;
        }
        return event;
    }

    private static byte[] bytes(String base64) {
        try {
            byte[] bytes = Base64.getUrlDecoder().decode(base64 == null ? "" : base64);
            if (bytes.length > 0) {
                return bytes;
            }
        } catch (IllegalArgumentException e) {
            // Refused below.
        }
        throw new Refusal(Code.INVALID_REQUEST, "a value is not base64url");
    }
}
