package splittheline.simulator.view;

import java.util.List;

/**
 * What the simulated world allows at the moment. A possible action can still be refused by the
 * scanner that has to carry it out. That answer is a result like any other.
 *
 * @param accepted whether this run takes free actions at all
 */
public record ActionsView(int step, boolean accepted, Choices choices, List<Option> options) {

    /** Values for the fields that an option leaves open. */
    public record Choices(
            long firstTicket, long lastTicket, List<String> groups, List<String> scanners,
            int longestDelay, List<Forged> forgeries) {}

    /** @param kind what it is shown as: TICKET, REQUEST, GRANT or RECEIPT */
    public record Forged(String name, String kind) {}

    /** @param obstacle why it is not possible, or null */
    public record Option(ActionView action, boolean possible, String obstacle) {}
}
