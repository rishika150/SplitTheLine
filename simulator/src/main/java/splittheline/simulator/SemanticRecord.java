package splittheline.simulator;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import splittheline.core.scanner.LocalSnapshot.GroupView;
import splittheline.simulator.StepRecord.Observed;
import splittheline.simulator.view.ReplayView;

/**
 * A simulation without anything that is random: no keys, nonces, signatures, digests or event ID. Two
 * simulations of the same actions have to agree on every line.
 */
final class SemanticRecord {
    private static final int DIFFERENCES_SHOWN = 10;

    private SemanticRecord() {}

    static List<String> of(Simulation simulation) {
        List<String> lines = new ArrayList<>();
        int events = 0;
        for (StepRecord record : simulation.history()) {
            lines.add("step " + record.step() + " "
                    + (record.action() == null ? "start" : record.action()));
            for (TraceEvent event : simulation.trace().after(events)) {
                if (event.sequence() <= record.lastEvent()) {
                    lines.add(line(event));
                }
            }
            events = record.lastEvent();
            for (Map.Entry<Integer, Observed> scanner
                    : new TreeMap<>(record.scanners()).entrySet()) {
                lines.add(line(scanner.getKey(), scanner.getValue()));
            }
            for (Message message : record.messages()) {
                lines.add(message.id() + " " + message.type() + " " + message.group() + " "
                        + message.from() + ">" + message.to() + " " + message.state() + " "
                        + message.attempts());
            }
            lines.add("monitor " + record.report().status());
        }
        return lines;
    }

    private static String line(TraceEvent event) {
        return "event " + event.sequence() + " " + event.kind() + " " + event.scanner() + " "
                + event.group() + " " + event.ticket() + " " + event.message() + " "
                + event.other() + " " + event.outcome() + " " + event.reason() + " "
                + event.causedBy() + " " + event.before() + ">" + event.after() + " "
                + event.journalSequence() + " " + new TreeSet<>(event.seenBy());
    }

    private static String line(int id, Observed scanner) {
        StringBuilder line = new StringBuilder("scanner " + id + " " + scanner.power() + " "
                + scanner.connected() + " " + scanner.snapshot().phase() + " "
                + scanner.snapshot().journalLength() + " " + scanner.snapshot().lastAdmission());
        for (GroupView view : scanner.snapshot().groups()) {
            line.append(" [").append(view.group().index()).append(' ').append(view.status())
                    .append(' ').append(Simulation.usedTickets(view)).append(']');
        }
        return line.toString();
    }

    static ReplayView compare(List<String> first, List<String> second) {
        List<String> differences = new ArrayList<>();
        for (int i = 0; i < Math.max(first.size(), second.size()); i++) {
            String left = i < first.size() ? first.get(i) : "nothing";
            String right = i < second.size() ? second.get(i) : "nothing";
            if (!left.equals(right) && differences.size() < DIFFERENCES_SHOWN) {
                differences.add(left + " | " + right);
            }
        }
        return new ReplayView(differences.isEmpty(), count(first, "step ") - 1,
                count(first, "event "), differences);
    }

    private static int count(List<String> lines, String prefix) {
        return (int) lines.stream().filter(line -> line.startsWith(prefix)).count();
    }
}
