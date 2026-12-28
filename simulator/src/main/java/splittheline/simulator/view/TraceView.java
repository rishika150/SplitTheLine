package splittheline.simulator.view;

import java.util.List;

public record TraceView(String perspective, int step, List<TraceEntry> events) {}
