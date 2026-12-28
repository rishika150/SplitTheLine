package splittheline.simulator;

import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import splittheline.core.Bytes;
import splittheline.simulator.Message.Attempt;

/**
 * The messages between scanners and what has become of them. It carries bytes and never looks into
 * them. A message is stored once, however often its sender shows it, and is never made again.
 *
 * <p>This is the channel from screen to camera. The connection to the venue server has no part in it.
 */
final class Transport {
    private final Map<String, Message> messages = new LinkedHashMap<>();
    /** Each message with each scanner that has already acted on it. */
    private final Set<String> accepted = new HashSet<>();

    /** The ID of these bytes: the one they have, or the one they will get. */
    String idOf(Bytes bytes) {
        for (Message message : messages.values()) {
            if (message.bytes().equals(bytes)) {
                return message.id();
            }
        }
        return "m" + (messages.size() + 1);
    }

    /** Takes a message that its sender has just committed. One that is already known stays as it is. */
    void add(Message.Type type, long group, int from, int to, Bytes bytes, int step, int cause) {
        String id = idOf(bytes);
        messages.putIfAbsent(id, new Message(
                id, type, group, from, to, bytes, step, cause, List.of(), null));
    }

    /** Null if there is no such message. */
    Message get(String id) {
        return messages.get(id);
    }

    List<Message> all() {
        return List.copyOf(messages.values());
    }

    /** Writes down that a message was held up to a camera, and what came of it. */
    void attempted(String id, Attempt attempt) {
        messages.computeIfPresent(id, (key, message) -> message.with(attempt));
    }

    void delay(String id, int untilStep) {
        messages.computeIfPresent(id, (key, message) -> message.delayedUntil(untilStep));
    }

    /** Delayed messages whose time has come, the longest waiting first. */
    List<Message> dueAt(int step) {
        return messages.values().stream()
                .filter(message -> message.dueAt() != null && message.dueAt() <= step)
                .sorted(Comparator.comparingInt(Message::dueAt)
                        .thenComparingInt(Message::createdBy))
                .toList();
    }

    void accepted(Message message, VirtualScanner reader) {
        accepted.add(message.id() + " " + reader.name());
    }

    boolean wasAccepted(Message message, VirtualScanner reader) {
        return accepted.contains(message.id() + " " + reader.name());
    }
}
