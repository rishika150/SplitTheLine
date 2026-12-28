package splittheline.simulator;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.UnaryOperator;
import splittheline.core.TicketGroup;
import splittheline.core.scanner.ScannerStore;
import splittheline.simulator.view.ObserverView;
import splittheline.simulator.view.ScannerView;
import splittheline.simulator.view.ServerView;

/** A simulation with the event open, and short names for what tests do with it. */
final class World implements AutoCloseable {
    static final String BLUE_01 = "Blue 01";
    static final String BLUE_02 = "Blue 02";

    final Path directory;
    final Simulation simulation;
    final List<Exception> failures = new ArrayList<>();

    World(Path parent) throws Exception {
        this(parent, Map.of());
    }

    World(Path parent, Map<String, UnaryOperator<ScannerStore>> storage) throws Exception {
        directory = Files.createTempDirectory(parent, "world");
        simulation = new Simulation("test", directory,
                (run, scanner, failure, cause) -> failures.add(cause), storage);
        perform(new Action.OpenEvent());
    }

    void perform(Action action) {
        simulation.perform(action);
    }

    /** The answer of the scanner's engine. */
    String scan(String scanner, long ticket) {
        perform(new Action.Scan(scanner, ticket));
        return lastOutcome();
    }

    /** The ID of the request. */
    String request(String scanner, String group, String from) {
        perform(new Action.RequestTransfer(scanner, group, from));
        return newest(Message.Type.REQUEST);
    }

    /** Requests, reads and commits. The grant is not shown to anybody yet. */
    String export(String group, String from, String to) {
        String request = request(to, group, from);
        deliver(request);
        perform(new Action.CommitTransfer(from, request));
        return newest(Message.Type.GRANT);
    }

    /** A whole transfer. Returns the grant. */
    String handOver(String group, String from, String to) {
        String grant = export(group, from, to);
        deliver(grant);
        deliver(newest(Message.Type.RECEIPT));
        return grant;
    }

    String deliver(String message) {
        return deliver(message, null);
    }

    String deliver(String message, String to) {
        perform(new Action.Deliver(message, to));
        return lastOutcome();
    }

    String newest(Message.Type type) {
        return simulation.latest().messages().stream().filter(message -> message.type() == type)
                .map(Message::id).reduce((first, second) -> second).orElseThrow();
    }

    String lastOutcome() {
        return events().stream().map(TraceEvent::outcome).filter(Objects::nonNull)
                .reduce((first, second) -> second).orElse(null);
    }

    List<TraceEvent> events() {
        return simulation.trace().upTo(simulation.trace().size());
    }

    /** The kinds of the events of the last step. */
    List<TraceEvent.Kind> lastKinds() {
        int step = simulation.latest().step();
        return events().stream().filter(event -> event.step() == step)
                .map(TraceEvent::kind).toList();
    }

    String status(String scanner, String group) {
        return Simulation.statusIn(simulation.latest().scanners().get(id(scanner)), group(group));
    }

    String holder(String group) {
        Integer holder = projection().holderOf(group(group));
        return holder == null ? null : SyntheticEvent.nameOf(holder);
    }

    ObserverView observer() {
        return projection().observer(null);
    }

    ScannerView scanner(String name) {
        return projection().scanner(id(name));
    }

    ServerView server() {
        return projection().server();
    }

    Projection projection() {
        return new Projection(simulation, simulation.latest());
    }

    String monitor() {
        return simulation.latest().report().status().name();
    }

    Obstacle obstacle(Action action) {
        return simulation.obstacle(action).orElse(null);
    }

    static int id(String scanner) {
        return scanner.charAt(0) - 'A' + 1;
    }

    private TicketGroup group(String label) {
        return simulation.manifest().groups().stream()
                .filter(group -> group.label().equals(label)).findFirst().orElseThrow();
    }

    @Override
    public void close() {
        simulation.close();
    }
}
