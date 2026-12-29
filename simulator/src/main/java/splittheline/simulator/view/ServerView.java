package splittheline.simulator.view;

import java.util.List;

/**
 * The simulated venue server's perspective: the manifest, and the journals it has been sent. It says
 * nothing about who holds a group now.
 *
 * @param reconciliation INCOMPLETE until every journal is here to its signed end and every handover is
 *     accounted for, then RECONCILED. CONTRADICTORY if the journals cannot all be true.
 * @param admissions what the received journals say, by ticket
 * @param conflictingTickets tickets that more than one journal admits
 * @param recent how many of the last events are newer than the step that the request names. It is an
 *     answer to the person running the simulation, and not something that the server knows.
 */
public record ServerView(
        String perspective, EventView event, List<Evidence> evidence,
        Coverage coverage, List<Admission> admissions, List<Transfer> transfers,
        List<Long> conflictingTickets, String reconciliation,
        List<LocalEntry> events, int recent) {

    /**
     * @param state NONE, PARTIAL while the journal has no signed end, or FINAL
     * @param reachable whether the server has a connection to it
     */
    public record Evidence(String scanner, String state, int entries, boolean reachable) {}

    /** @param missing scanners without a signed end of their journal */
    public record Coverage(boolean complete, List<String> missing) {}

    public record Admission(long ticket, String group, String scanner) {}

    /** @param reportedBy the scanners whose journals contain this grant */
    public record Transfer(String group, String from, String to, List<String> reportedBy) {}
}
