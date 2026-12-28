package splittheline.simulator.view;

import java.time.Instant;

/**
 * A run and its controls. This is for the person running the simulation. It holds nothing that the
 * scanners do not know themselves, apart from how many steps and milestones there have been.
 *
 * @param mode GUIDED or SANDBOX
 * @param status ACTIVE, COMPLETED, SCENARIO_FAILED or BROKEN
 * @param step number of actions carried out, which the next command has to name
 * @param milestone last completed milestone of a guided run, or null in a sandbox
 */
public record RunView(
        String id, String mode, String status, int step, int stepLimit, Integer milestone,
        Integer milestones, Instant expiresAt) {}
