package splittheline.simulator.view;

import java.util.List;

/**
 * One scanner's perspective, made from its own committed records, the signed messages in them and
 * what it has answered since it was last started. It says nothing else about anybody else.
 *
 * @param simulatedBattery its own percentage, as the scenario has it, or null. Never measured.
 * @param available false when the scanner is not running. Then this is what it knew last.
 * @param phase READY, OPEN or CLOSED
 * @param others the other scanners, with only what this one holds signed evidence for
 * @param toShow messages that it still offers
 * @param requestsRead how many requests it has read and could still answer
 * @param answers what it has answered since it was started. A restart forgets this.
 * @param recent how many of the last answers are newer than the step that the request names. It is an
 *     answer to the person running the simulation, and not something that the scanner knows.
 * @param journal its durable record
 */
public record ScannerView(
        String perspective, String name, String role, Integer simulatedBattery,
        boolean available, boolean connected, String phase, EventView event, List<GroupAuthority> groups,
        Long lastAdmission, List<Other> others, List<Offer> toShow, int requestsRead,
        List<LocalEntry> answers, int recent, List<JournalLine> journal) {

    public record Other(String name, String role, List<Fact> known) {}

    /**
     * @param kind GAVE_GROUP_UP or RECEIVED_GROUP
     * @param evidence the signed message that shows it: GRANT or RECEIPT
     */
    public record Fact(String kind, String group, String evidence, long journalSequence) {}

    /** @param type REQUEST, GRANT or RECEIPT */
    public record Offer(String type, String group, String to) {}

    /** @param digest links this entry to all earlier ones */
    public record JournalLine(
            long sequence, String kind, String group, Long ticket, String digest) {}
}
