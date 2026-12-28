package splittheline.simulator.view;

import java.time.Instant;

/**
 * A run and its controls. This is for the person running the simulation. It holds nothing that the
 * scanners do not know themselves, apart from how many steps and milestones there have been.
 *
 * @param mode GUIDED or SANDBOX
 * @param status ACTIVE, COMPLETED, SCENARIO_FAILED or BROKEN
 * @param step number of actions carried out, which the next command has to name
 * @param origin where a copy was made, or null. A copy of a copy has the same one. A reset goes there.
 * @param milestone last completed milestone of a guided run, or null in a sandbox
 */
public record RunView(
        String id, String mode, String status, int step, int stepLimit, Integer milestone,
        Integer milestones, Origin origin, Instant expiresAt) {

    /** @param run may be gone by now. The copy does not need it. */
    public record Origin(String run, int step) {}
}
