package splittheline.simulator.view;

import java.util.List;

/** Everything there is to see from outside. No scanner and no server has this. */
public record ObserverView(
        String perspective, int step, int latestStep, EventView event, List<Scanner> scanners,
        List<Group> groups, List<Message> messages, Totals totals, List<Rejection> rejected,
        ServerView server, Monitor monitor, Guide guide) {

    /**
     * @param power RUNNING, OFF or LOST. The rest is the last that was seen of it if it is not running.
     * @param phase READY, OPEN or CLOSED
     * @param simulatedBattery percentage that the scenario gives it, or null. Never measured.
     */
    public record Scanner(
            String name, String role, Integer simulatedBattery, String power, boolean connected,
            String phase,
            List<GroupAuthority> groups, long journalLength, Long lastAdmission) {}

    /**
     * @param state HELD, IN_TRANSIT while nobody holds it, HOLDER_UNAVAILABLE or CLOSED
     * @param holder null while nobody holds it
     * @param path everyone who has held it or was sent it, in order
     */
    public record Group(
            String label, long firstTicket, long lastTicket, String state, String holder,
            List<Long> admittedTickets, List<String> path) {}

    /**
     * @param state WAITING, DELAYED, MISSED if it was shown and not read by its recipient, or DELIVERED
     * @param size of the signed bytes
     * @param createdBy sequence of the trace event that created it
     * @param dueAtStep when a delayed message will be shown
     */
    public record Message(
            String id, String type, String group, String from, String to, String state, int size,
            int createdAtStep, int createdBy, Integer dueAtStep, List<Attempt> attempts) {}

    /** @param result READ, DROPPED or NOT_SHOWN */
    public record Attempt(int step, String shownTo, String result, boolean fromCopy) {}

    /**
     * @param admitted tickets that were let in
     * @param duplicateAdmissions times that a ticket was let in again
     * @param failed scans without an answer that anyone may act on
     */
    public record Totals(
            int admitted, int duplicateAdmissions, int rejected, int failed, int transfers) {}

    /** A refused scan. No scanner writes these down. */
    public record Rejection(
            int event, int step, String scanner, long ticket, String group, String outcome) {}

    /** @param status VERIFIED, INSUFFICIENT_EVIDENCE or VIOLATED */
    public record Monitor(String status, List<Check> checks) {}

    public record Check(String rule, String status, String detail, Integer step) {}

    /**
     * Null in a sandbox.
     *
     * @param status IN_PROGRESS, COMPLETED or FAILED
     */
    public record Guide(String status, int completed, List<Milestone> milestones) {}

    /**
     * @param step the step that the milestone ended with, or null if it has not been reached
     * @param decision whether the visitor is asked what to do here
     * @param results what was expected of the engine, and what it did
     */
    public record Milestone(
            int number, String id, String name, boolean decision, Integer step,
            List<Expectation> results) {}

    public record Expectation(String what, String expected, String actual, boolean met) {}
}
