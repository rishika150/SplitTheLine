package splittheline.organizer.server;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;
import splittheline.core.Bytes;
import splittheline.evidence.DeviceProof;
import splittheline.organizer.server.Refusal.Code;

/** Random values that can be used once and for a short time. A restart of the server forgets them all. */
@Component
class Challenges {
    /** What a challenge was given out for. */
    record Use(String what, String event, int device) {}

    private record Given(Use use, Instant until) {}

    private static final int MOST = 10_000;

    private final SecureRandom random = new SecureRandom();
    private final Map<Bytes, Given> given = new ConcurrentHashMap<>();
    private final Clock clock;

    Challenges(Clock clock) {
        this.clock = clock;
    }

    byte[] give(Use use, Duration lifetime) {
        Instant now = clock.instant();
        given.values().removeIf(one -> one.until().isBefore(now));
        if (given.size() >= MOST) {
            throw new Refusal(Code.TOO_MANY_ATTEMPTS, "too many challenges are waiting for an answer");
        }
        byte[] challenge = new byte[DeviceProof.CHALLENGE_SIZE];
        random.nextBytes(challenge);
        given.put(Bytes.of(challenge), new Given(use, now.plus(lifetime)));
        return challenge;
    }

    /** Whatever comes of it, a challenge is gone after the first try. */
    Optional<Use> take(byte[] challenge) {
        Given found = given.remove(Bytes.of(challenge));
        return found == null || found.until().isBefore(clock.instant())
                ? Optional.empty() : Optional.of(found.use());
    }
}
