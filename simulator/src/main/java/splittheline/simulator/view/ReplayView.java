package splittheline.simulator.view;

import java.util.List;

/**
 * The same actions carried out again by new scanners with new keys. Signatures, nonces and digests
 * always differ, so what is compared is what happened and what the scanners' records say.
 */
public record ReplayView(
        boolean equivalent, int steps, int events, List<String> differences) {}
