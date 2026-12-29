package splittheline.simulator;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;
import splittheline.core.TicketGroup;
import splittheline.simulator.TraceEvent.Kind;
import splittheline.simulator.view.ObserverView;
import splittheline.simulator.view.ObserverView.Expectation;
import splittheline.simulator.view.ServerView;

/**
 * The missing receipt, in nine milestones. It gives commands and says what should come of them. What
 * does come of them is up to the scanners, and is compared afterwards. The first expectation that is
 * not met ends the scenario and stays on show.
 */
final class GuidedScenario {
    private static final String BLUE_01 = "Blue 01";
    private static final String BLUE_02 = "Blue 02";

    /** @param decision whether the visitor is asked here what a scanner should do */
    record Milestone(
            int number, String id, String name, boolean decision, Consumer<Story> play) {}

    static final List<Milestone> MILESTONES = List.of(
            new Milestone(1, "offline", "Offline", false, story -> {
                story.act(new Action.OpenEvent());
                story.act(new Action.Disconnect("A"));
                story.act(new Action.Disconnect("E"));
                story.expectGroup("A", BLUE_01, "ACTIVE");
                story.expectGroup("A", BLUE_02, "ACTIVE");
                story.expectGroup("E", BLUE_02, Simulation.NOT_HELD);
                story.expect("scanners that the server can reach", "B C D F",
                        story.reachable());
            }),
            new Milestone(2, "first-scan", "First scan", false, story -> {
                story.scan("A", 145, "ADMITTED");
                story.scan("E", 145, "WRONG_GROUP");
                story.act(new Action.RequestTransfer("E", BLUE_02, "A"));
                story.expectGroup("E", BLUE_02, "REQUESTED");
            }),
            new Milestone(3, "in-transit", "In transit", false, story -> {
                String request = story.message(Message.Type.REQUEST);
                story.act(new Action.Deliver(request, null));
                story.act(new Action.CommitTransfer("A", request));
                story.expectGroup("A", BLUE_02, "SENT_UNCONFIRMED");
                story.expectGroup("E", BLUE_02, "REQUESTED");
                story.expect("holder of " + BLUE_02, "nobody", story.holder(BLUE_02));
                story.expectGroup("A", BLUE_01, "ACTIVE");
            }),
            new Milestone(4, "delivered", "Delivered", false, story -> {
                story.act(new Action.Deliver(story.message(Message.Type.GRANT), null));
                story.expect("answer of E to the grant", "IMPORTED", story.lastOutcome());
                story.expect("holder of " + BLUE_02, "E", story.holder(BLUE_02));
                story.expect("tickets that E knows to be used", "[145]",
                        story.used("E", BLUE_02));
                story.expect("receipts that E can show", "1",
                        story.count(Message.Type.RECEIPT));
            }),
            new Milestone(5, "receipt-lost", "Receipt lost", true, story -> {
                story.act(new Action.Drop(story.message(Message.Type.RECEIPT)));
                story.expectGroup("A", BLUE_02, "SENT_UNCONFIRMED");
                story.expect("holder of " + BLUE_02, "E", story.holder(BLUE_02));
                story.expect("journal entries that the server has", "0", story.uploaded());
            }),
            new Milestone(6, "copy-refused", "Copy refused", false,
                    story -> story.scan("E", 145, "ALREADY_ADMITTED")),
            new Milestone(7, "retry", "Retry", false, story -> {
                story.scan("A", 146, "TRANSFER_PENDING");
                story.scan("E", 146, "ADMITTED");
                story.act(new Action.Restart("A"));
                story.expectGroup("A", BLUE_02, "SENT_UNCONFIRMED");
                story.act(new Action.Deliver(story.message(Message.Type.GRANT), null));
                story.expect("answer of E to the same grant", "ALREADY_IMPORTED",
                        story.lastOutcome());
                story.expect("receipts that E has ever made", "1",
                        story.count(Message.Type.RECEIPT));
                story.scan("E", 146, "ALREADY_ADMITTED");
            }),
            new Milestone(8, "confirmed", "Confirmed", false, story -> {
                story.act(new Action.Deliver(story.message(Message.Type.RECEIPT), null));
                story.expect("answer of A to the receipt", "ACKNOWLEDGED", story.lastOutcome());
                story.expectGroup("A", BLUE_02, "SENT_CONFIRMED");
                story.expect("holder of " + BLUE_02, "E", story.holder(BLUE_02));
            }),
            new Milestone(9, "synced", "Synced", false, GuidedScenario::sync));

    private GuidedScenario() {}

    private static void sync(Story story) {
        story.act(new Action.Reconnect("A"));
        story.act(new Action.Reconnect("E"));
        for (String scanner : List.of("A", "B", "C", "D", "E", "F")) {
            story.act(new Action.Close(scanner));
            story.expect("answer of " + scanner + " to closing", "CLOSED", story.lastOutcome());
        }
        story.act(new Action.Upload("E"));
        story.expect("evidence is complete after E", "false", story.server().coverage().complete());
        story.expect("reconciliation after E", "INCOMPLETE", story.server().reconciliation());
        story.expect("admissions that the server knows of", "[146 at E]", story.known());
        for (String scanner : List.of("A", "B", "C", "D", "F")) {
            story.act(new Action.Upload(scanner));
        }
        ServerView server = story.server();
        story.expect("evidence is complete", "true", server.coverage().complete());
        story.expect("reconciliation", "RECONCILED", server.reconciliation());
        story.expect("admissions that the server knows of", "[145 at A, 146 at E]",
                story.known());
        story.expect("transfers that the server knows of", "[Blue 02 from A to E]",
                server.transfers().stream().map(transfer -> transfer.group() + " from "
                        + transfer.from() + " to " + transfer.to()).toList());
        ObserverView.Totals totals = story.observer().totals();
        story.expect("tickets admitted", "2", totals.admitted());
        story.expect("tickets admitted twice", "0", totals.duplicateAdmissions());
        story.expect("transfers", "1", totals.transfers());
        story.expect("scans that were refused",
                "[145 at E: WRONG_GROUP, 145 at E: ALREADY_ADMITTED, "
                        + "146 at A: TRANSFER_PENDING, 146 at E: ALREADY_ADMITTED]",
                story.observer().rejected().stream().map(scan -> scan.ticket() + " at "
                        + scan.scanner() + ": " + scan.outcome()).toList());
        story.expect("correctness monitor", "VERIFIED", story.observer().monitor().status());
    }

    /** An expectation was not met. Everything that happened stays as it is. */
    static final class UnmetException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    /** Gives commands to one simulation, and compares what can be observed afterwards. */
    static final class Story {
        private final Simulation simulation;
        private final List<Expectation> results = new ArrayList<>();

        Story(Simulation simulation) {
            this.simulation = simulation;
        }

        List<Expectation> results() {
            return List.copyOf(results);
        }

        /** An action that the simulated world does not allow ends the scenario as well. */
        void act(Action action) {
            try {
                simulation.perform(action);
            } catch (SimulatorException e) {
                expect(Actions.view(action).type() + " is possible", "true", e.reason());
            }
        }

        void scan(String scanner, long ticket, String outcome) {
            act(new Action.Scan(scanner, ticket));
            expect("answer of " + scanner + " to ticket " + ticket, outcome, lastOutcome());
        }

        void expect(String what, String expected, Object actual) {
            boolean met = expected.equals(String.valueOf(actual));
            results.add(new Expectation(what, expected, String.valueOf(actual), met));
            if (!met) {
                throw new UnmetException();
            }
        }

        void expectGroup(String scanner, String label, String status) {
            expect(label + " at " + scanner, status, Simulation.statusIn(
                    simulation.latest().scanners().get(idOf(scanner)), group(label)));
        }

        /** The last answer that a scanner's engine gave. */
        String lastOutcome() {
            return simulation.trace().upTo(simulation.trace().size()).stream()
                    .filter(event -> event.kind() != Kind.RECEIPT_CREATED)
                    .map(TraceEvent::outcome).filter(Objects::nonNull)
                    .reduce((first, second) -> second).orElse("none");
        }

        /** The newest message of a type. Fails the scenario if there is none. */
        String message(Message.Type type) {
            String found = simulation.latest().messages().stream()
                    .filter(message -> message.type() == type)
                    .map(Message::id).reduce((first, second) -> second).orElse(null);
            if (found == null) {
                expect("a " + type.name().toLowerCase(Locale.ROOT) + " exists",
                        "true", false);
            }
            return found;
        }

        long count(Message.Type type) {
            return simulation.latest().messages().stream()
                    .filter(message -> message.type() == type).count();
        }

        String holder(String label) {
            Integer holder = projection().holderOf(group(label));
            return holder == null ? "nobody" : SyntheticEvent.nameOf(holder);
        }

        List<Long> used(String scanner, String label) {
            return simulation.latest().scanners().get(idOf(scanner)).snapshot()
                    .group(group(label).index()).map(Simulation::usedTickets).orElse(List.of());
        }

        String reachable() {
            return String.join(" ", server().evidence().stream()
                    .filter(ServerView.Evidence::reachable)
                    .map(ServerView.Evidence::scanner).toList());
        }

        int uploaded() {
            return server().evidence().stream().mapToInt(ServerView.Evidence::entries).sum();
        }

        List<String> known() {
            return server().admissions().stream()
                    .map(admission -> admission.ticket() + " at " + admission.scanner()).toList();
        }

        ServerView server() {
            return projection().server();
        }

        ObserverView observer() {
            return projection().observer(null);
        }

        private Projection projection() {
            return new Projection(simulation, simulation.latest());
        }

        private TicketGroup group(String label) {
            return simulation.manifest().groups().stream()
                    .filter(group -> group.label().equals(label)).findFirst().orElseThrow();
        }

        private static int idOf(String scanner) {
            return scanner.charAt(0) - 'A' + 1;
        }
    }
}
