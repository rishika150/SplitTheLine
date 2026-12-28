package splittheline.simulator.view;

import java.util.List;

/**
 * What one scanner's own records say about one group.
 *
 * @param status REQUESTED, ACTIVE, SENT_UNCONFIRMED or SENT_CONFIRMED
 * @param usedTickets tickets known here to be used, or null while the group has not arrived
 * @param unknown what this scanner cannot know: GRANT_ISSUED, GRANT_ARRIVED, CURRENT_HOLDER or
 *     LATER_ADMISSIONS
 */
public record GroupAuthority(
        String label, long firstTicket, long lastTicket, String status, List<Long> usedTickets,
        List<String> unknown) {}
