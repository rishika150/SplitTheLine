package splittheline.organizer.server;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import splittheline.organizer.server.Refusal.Code;

/** Slows down whoever keeps guessing a password or a code. */
@Component
class Attempts {
    private static final int MOST = 10;
    private static final Duration PERIOD = Duration.ofMinutes(5);
    private static final int MOST_NAMES = 10_000;

    private final Map<String, Deque<Instant>> failures = new LinkedHashMap<>();
    private final Clock clock;

    Attempts(Clock clock) {
        this.clock = clock;
    }

    synchronized void require(String what) {
        Deque<Instant> recent = failures.get(what);
        if (recent != null) {
            recent.removeIf(time -> time.isBefore(clock.instant().minus(PERIOD)));
            if (recent.size() >= MOST) {
                throw new Refusal(Code.TOO_MANY_ATTEMPTS, "too many attempts, wait a few minutes");
            }
        }
    }

    synchronized void failed(String what) {
        failures.computeIfAbsent(what, name -> new ArrayDeque<>()).add(clock.instant());
        if (failures.size() > MOST_NAMES) {
            failures.remove(failures.keySet().iterator().next());
        }
    }

    synchronized void succeeded(String what) {
        failures.remove(what);
    }
}
