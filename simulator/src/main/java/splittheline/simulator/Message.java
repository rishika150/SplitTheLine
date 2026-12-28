package splittheline.simulator;

import java.util.ArrayList;
import java.util.List;
import splittheline.core.Bytes;

/**
 * A signed message on its way from one scanner's screen to another one's camera. Its bytes are the
 * ones the sender committed and never change. What changes is only what has happened to it.
 *
 * @param createdBy sequence of the trace event that created it
 * @param dueAt the step after which it is shown by itself, or null
 */
record Message(
        String id, Type type, long group, int from, int to, Bytes bytes, int createdAt,
        int createdBy, List<Attempt> attempts, Integer dueAt) {

    enum Type { REQUEST, GRANT, RECEIPT }

    enum State {
        /** Not shown to anyone yet. */
        WAITING,
        DELAYED,
        /** Shown at least once, and not read by its recipient yet. The sender still has it. */
        MISSED,
        /** Read by its recipient at least once. */
        DELIVERED
    }

    enum Result {
        READ,
        /** Shown, but nothing was read. */
        DROPPED,
        /** It was due, but one of the two scanners was not running. */
        NOT_SHOWN
    }

    /** @param fromCopy whether it came from an earlier reader's copy and not the sender's screen */
    record Attempt(int step, int shownTo, Result result, boolean fromCopy) {}

    Message {
        attempts = List.copyOf(attempts);
    }

    Message with(Attempt attempt) {
        List<Attempt> more = new ArrayList<>(attempts);
        more.add(attempt);
        return new Message(id, type, group, from, to, bytes, createdAt, createdBy, more, null);
    }

    Message delayedUntil(int step) {
        return new Message(id, type, group, from, to, bytes, createdAt, createdBy, attempts, step);
    }

    /** Whether some camera has read it, so that a copy exists besides the sender's own. */
    boolean wasRead() {
        return attempts.stream().anyMatch(attempt -> attempt.result() == Result.READ);
    }

    State state() {
        if (attempts.stream().anyMatch(attempt ->
                attempt.result() == Result.READ && attempt.shownTo() == to)) {
            return State.DELIVERED;
        }
        if (dueAt != null) {
            return State.DELAYED;
        }
        return attempts.isEmpty() ? State.WAITING : State.MISSED;
    }
}
