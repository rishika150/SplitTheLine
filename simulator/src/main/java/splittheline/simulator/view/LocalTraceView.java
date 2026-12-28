package splittheline.simulator.view;

import java.util.List;

/**
 * What a scanner or the server noticed.
 *
 * @param recent how many of the last events are newer than the step that the request names. It is an
 *     answer to the person running the simulation, and not something that the perspective knows.
 */
public record LocalTraceView(String perspective, int recent, List<LocalEntry> events) {}
