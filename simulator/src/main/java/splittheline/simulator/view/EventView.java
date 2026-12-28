package splittheline.simulator.view;

import java.util.List;

/** The event as its signed manifest describes it. Every scanner and the server have this. */
public record EventView(
        String name, long tickets, int maxTransfers, List<Group> groups, List<Scanner> scanners) {

    public record Group(String label, long firstTicket, long lastTicket, String firstOwner) {}

    /** @param role SCANNER or SPARE */
    public record Scanner(String name, String role) {}
}
