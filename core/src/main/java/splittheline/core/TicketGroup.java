package splittheline.core;

/**
 * A run of consecutive tickets that is held, and handed over, as one unit. The label is printed on
 * its tickets and on its sign, and does not change when another device takes over.
 *
 * @param index position of the group in the event, from 0
 * @param owner device that holds the group when the event opens
 */
public record TicketGroup(long index, String label, int owner, long firstTicket, long lastTicket) {
    public static final int MAX_SIZE = 125;

    /** The group at this index, with the boundaries that an event of this size gives it. */
    public static TicketGroup of(long index, String label, int owner, long ticketCount) {
        long first = index * MAX_SIZE + 1;
        return new TicketGroup(
                index, label, owner, first, Math.min(first + MAX_SIZE - 1, ticketCount));
    }

    static long indexOf(long ticket) {
        return (ticket - 1) / MAX_SIZE;
    }

    public int size() {
        return (int) (lastTicket - firstTicket + 1);
    }

    public int positionOf(long ticket) {
        if (ticket < firstTicket || ticket > lastTicket) {
            throw new IllegalArgumentException("ticket " + ticket + " is not in group " + index);
        }
        return (int) (ticket - firstTicket);
    }
}
