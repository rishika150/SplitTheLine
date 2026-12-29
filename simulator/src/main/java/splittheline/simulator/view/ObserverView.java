package splittheline.simulator.view;

import java.util.List;

/** Everything there is to see from outside. No scanner and no server has this. */
public record ObserverView(
        String perspective, int step, int latestStep, EventView event, List<Scanner> scanners,
        List<Group> groups, List<Message> messages, Totals totals, List<Rejection> rejected,
        ServerView server, Monitor monitor, Assessment assessment, Guide guide) {

    /**
     * @param power RUNNING, OFF or LOST. The rest is the last that was seen of it if it is not running.
     * @param phase READY, OPEN or CLOSED
     * @param requestsRead IDs of the requests that it could answer now. A restart forgets them.
     * @param simulatedBattery percentage that the scenario gives it, or null. Never measured.
     */
    public record Scanner(
            String name, String role, Integer simulatedBattery, String power, boolean connected,
            String phase,
            List<GroupAuthority> groups, List<String> requestsRead, long journalLength,
            Long lastAdmission) {}

    /**
     * @param state HELD, IN_TRANSIT while nobody holds it, HOLDER_UNAVAILABLE or CLOSED
     * @param holder null while nobody holds it
     * @param availability whether its tickets can be admitted: AVAILABLE, PAUSED if that can still
     *     change, STOPPED if it never can, or CLOSED
     * @param cause what stands in the way, or null. NOT_OPEN, HOLDER_OFF, HOLDER_LOST,
     *     GRANT_ON_ITS_WAY, SENDER_OFF, RECIPIENT_OFF, GRANT_LOST or RECIPIENT_LOST
     * @param path everyone who has held it or was sent it, in order
     * @param movesLeft how often it can still be handed over
     */
    public record Group(
            String label, long firstTicket, long lastTicket, String state, String holder,
            String availability, String cause, List<Long> admittedTickets, List<String> path,
            int movesLeft) {}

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

    /**
     * A refused scan. No scanner writes these down.
     *
     * @param reason what exactly was wrong with the record, if that was why
     * @param forgery what was shown, if it was not a genuine ticket
     * @param usedBefore whether the ticket had been admitted anywhere by then. Only the observer can
     *     tell, and only this makes a refusal one that stopped a second entry. Null for a forgery.
     */
    public record Rejection(
            int event, int step, String scanner, long ticket, String group, String outcome,
            String reason, String forgery, Boolean usedBefore) {}

    /** @param status VERIFIED, INSUFFICIENT_EVIDENCE or VIOLATED */
    public record Monitor(String status, List<Check> checks) {}

    /**
     * Three questions that have nothing to do with each other. A group can have stopped for good while
     * no rule was broken, and nothing can be seen of a scanner that is away.
     *
     * @param safety NO_VIOLATION_SEEN or VIOLATED
     * @param brokenRules the rules of the monitor that were broken
     * @param stopped groups that nobody can ever admit again
     * @param paused groups that nobody can admit now
     * @param evidence COMPLETE while every scanner can be observed, or INCOMPLETE
     * @param unseen the scanners that cannot, with what is known of them
     */
    public record Assessment(
            String safety, List<String> brokenRules, List<String> stopped, List<String> paused,
            String evidence, List<Unseen> unseen) {}

    /** @param lastHeld groups that it held when it was last seen, and still counts as holding */
    public record Unseen(String scanner, boolean forGood, List<String> lastHeld) {}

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
