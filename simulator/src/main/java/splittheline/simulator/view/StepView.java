package splittheline.simulator.view;

import java.util.List;

/**
 * One action and what it changed. For the observer.
 *
 * @param milestone the guided milestone that it belongs to, or null
 * @param firstEvent sequence of its first event in the observer's trace, or null if it caused none
 */
public record StepView(
        int step, ActionView action, Integer milestone, Integer firstEvent, int lastEvent,
        List<Change> changes) {

    /**
     * What a scanner's own record of a group said before and after.
     *
     * @param before NOT_HELD, REQUESTED, ACTIVE, SENT_UNCONFIRMED or SENT_CONFIRMED
     */
    public record Change(
            String scanner, String group, String before, String after, int usedBefore,
            int usedAfter) {}
}
