package splittheline.core.scanner;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import splittheline.core.Bytes;
import splittheline.core.TicketGroup;
import splittheline.core.UsedBitmap;

/**
 * What one device knows, read from its own committed records alone. It says nothing about where any
 * other device stands beyond the signed messages that have reached this one.
 *
 * @param groups only the groups this device has something on record about, by index
 * @param lastAdmission the latest ticket admitted here. After a restart nobody can tell whether the
 *     result was seen, so a supervisor should check it. It must not be admitted again.
 * @param journalLength sequence of the latest journal entry
 * @param finalHead present once this device has closed
 */
public record LocalSnapshot(
        UUID eventId,
        int device,
        Phase phase,
        List<GroupView> groups,
        Optional<Long> lastAdmission,
        long journalLength,
        Bytes journalHead,
        Optional<Bytes> finalHead) {

    public LocalSnapshot {
        groups = List.copyOf(groups);
    }

    public Optional<GroupView> group(long index) {
        return groups.stream().filter(view -> view.group().index() == index).findFirst();
    }

    /**
     * @param used empty while the group has not arrived, because its history is unknown here
     * @param messages signed messages that another device may still be waiting for
     */
    public record GroupView(
            TicketGroup group,
            Status status,
            Optional<UsedBitmap> used,
            List<Message> messages) {

        public GroupView {
            messages = List.copyOf(messages);
        }
    }

    public enum Status {
        /** Asked for. A grant may already exist. */
        REQUESTED,
        /** This device may admit the group's tickets while the event is open. */
        ACTIVE,
        /** Given up for good. Whether the grant has arrived is unknown. */
        SENT_UNCONFIRMED,
        /** Given up for good, with the recipient's receipt. */
        SENT_CONFIRMED
    }

    /**
     * @param to device that the message is for
     * @param envelope the same bytes every time
     */
    public record Message(Type type, int to, Bytes envelope) {
        public enum Type { REQUEST, GRANT, RECEIPT }
    }
}
