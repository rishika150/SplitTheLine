package splittheline.simulator.view;

import java.util.List;

/**
 * What a command did. A repeated command gets exactly this again.
 *
 * @param fromStep the step that the command was given at
 * @param events the observer's events that it caused
 */
public record CommandView(
        String commandId, int fromStep, RunView run, List<TraceEntry> events) {}
