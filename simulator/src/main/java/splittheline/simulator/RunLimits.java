package splittheline.simulator;

import java.time.Duration;

/**
 * What a public demonstration may use. These are cautious defaults and not a measured capacity. The
 * size of the event itself is fixed: six scanners and 1,000 tickets.
 *
 * @param runs at the same time, for everyone together
 * @param creationsPerMinute new runs, resets, branches and replays, for everyone together, because
 *     sessions cost nothing to replace
 * @param idleWhenFull once every place is taken, a run that nobody has used for this long gives its place
 *     to a new one. Otherwise a single program without cookies could keep everybody out for {@code idle}.
 */
public record RunLimits(
        int runs, int runsPerSession, int creationsPerMinute, int steps, Duration idle,
        Duration idleWhenFull) {

    public RunLimits {
        if (runs < 1 || runsPerSession < 1 || creationsPerMinute < 1 || steps < 1
                || idle.isNegative() || idle.isZero()
                || idleWhenFull.isNegative() || idleWhenFull.isZero()) {
            throw new IllegalArgumentException("limits have to be positive");
        }
    }

    public static RunLimits publicDemonstration() {
        return new RunLimits(40, 3, 60, 300, Duration.ofMinutes(20), Duration.ofMinutes(2));
    }
}
