package splittheline.simulator;

import java.util.List;
import java.util.Map;
import splittheline.core.scanner.LocalSnapshot;

/**
 * Everything there was to see after one action. Records are never changed, and share what stayed the
 * same, so looking back needs no database and cannot disturb one.
 *
 * @param action null for the state before the first action
 * @param lastEvent sequence of the last trace event so far
 * @param forged records that were shown and are not genuine
 * @param paths for each group that has moved, its holders in order
 */
record StepRecord(
        int step, Action action, int lastEvent, Map<Integer, Observed> scanners,
        List<Message> messages, List<Forgery.Shown> forged, Map<String, List<String>> paths, EvidenceInbox inbox,
        CorrectnessMonitor.Report report) {

    StepRecord {
        scanners = Map.copyOf(scanners);
        messages = List.copyOf(messages);
        forged = List.copyOf(forged);
        paths = Map.copyOf(paths);
    }

    /**
     * One scanner from the outside.
     *
     * @param snapshot its own view, or the last one before it went away
     * @param startedAfter events up to this sequence happened before its process last started, so it
     *     only remembers those that it wrote down
     */
    record Observed(
            VirtualScanner.Power power, boolean connected, LocalSnapshot snapshot,
            int startedAfter, List<String> requestsRead) {
        Observed {
            requestsRead = List.copyOf(requestsRead);
        }
    }
}
