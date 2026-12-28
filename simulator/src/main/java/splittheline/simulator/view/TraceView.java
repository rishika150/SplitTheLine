package splittheline.simulator.view;

import java.util.List;

/** Everything that happened, as only the observer can see it. */
public record TraceView(String perspective, int step, List<TraceEntry> events) {}
