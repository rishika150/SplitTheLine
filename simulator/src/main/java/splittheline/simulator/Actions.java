package splittheline.simulator;

import java.util.Objects;
import java.util.stream.Stream;
import splittheline.simulator.SimulatorException.Code;
import splittheline.simulator.view.ActionView;

/** Actions as a client names them. */
final class Actions {
    private Actions() {}

    static ActionView view(Action action) {
        return switch (action) {
            case Action.OpenEvent open -> of("OPEN_EVENT", null);
            case Action.Scan a -> new ActionView(
                    "SCAN", a.scanner(), a.ticket(), null, null, null, null, null);
            case Action.RequestTransfer a -> new ActionView(
                    "REQUEST_TRANSFER", a.scanner(), null, a.group(), a.from(), null, null, null);
            case Action.CommitTransfer a -> new ActionView(
                    "COMMIT_TRANSFER", a.scanner(), null, null, null, a.message(), null, null);
            case Action.ShowForged a -> new ActionView("SHOW_FORGED", a.scanner(), a.ticket(),
                    a.group(), null, null, null, null, a.forgery().name());
            case Action.Deliver a -> new ActionView(
                    "DELIVER", null, null, null, null, a.message(), a.to(), null);
            case Action.Drop a -> new ActionView(
                    "DROP", null, null, null, null, a.message(), null, null);
            case Action.Delay a -> new ActionView(
                    "DELAY", null, null, null, null, a.message(), null, a.actions());
            case Action.Disconnect a -> of("DISCONNECT", a.scanner());
            case Action.Reconnect a -> of("RECONNECT", a.scanner());
            case Action.Restart a -> of("RESTART", a.scanner());
            case Action.PowerOff a -> of("POWER_OFF", a.scanner());
            case Action.PowerOn a -> of("POWER_ON", a.scanner());
            case Action.Lose a -> of("LOSE", a.scanner());
            case Action.Close a -> of("CLOSE", a.scanner());
            case Action.Upload a -> of("UPLOAD", a.scanner());
        };
    }

    private static ActionView of(String type, String scanner) {
        return new ActionView(type, scanner, null, null, null, null, null, null);
    }

    /** Needs exactly the fields that belong to the type. Opening the event is not on offer. */
    static Action parse(ActionView view) {
        if (view == null || view.type() == null) {
            throw new SimulatorException(Code.INVALID_REQUEST, "an action needs a type");
        }
        Action action = switch (view.type()) {
            case "SCAN" -> new Action.Scan(
                    need(view.scanner(), "scanner"), need(view.ticket(), "ticket"));
            case "REQUEST_TRANSFER" -> new Action.RequestTransfer(need(view.scanner(), "scanner"),
                    need(view.group(), "group"), need(view.from(), "from"));
            case "COMMIT_TRANSFER" -> new Action.CommitTransfer(
                    need(view.scanner(), "scanner"), need(view.message(), "message"));
            case "SHOW_FORGED" -> {
                Forgery forgery = forgery(need(view.forgery(), "forgery"));
                boolean ticket = forgery.kind() == Forgery.Kind.TICKET;
                yield new Action.ShowForged(need(view.scanner(), "scanner"), forgery,
                        ticket ? null : need(view.group(), "group"),
                        ticket ? need(view.ticket(), "ticket") : null);
            }
            case "DELIVER" ->
                    new Action.Deliver(need(view.message(), "message"), view.to());
            case "DROP" -> new Action.Drop(need(view.message(), "message"));
            case "DELAY" -> new Action.Delay(
                    need(view.message(), "message"), need(view.actions(), "actions"));
            case "DISCONNECT" -> new Action.Disconnect(need(view.scanner(), "scanner"));
            case "RECONNECT" -> new Action.Reconnect(need(view.scanner(), "scanner"));
            case "RESTART" -> new Action.Restart(need(view.scanner(), "scanner"));
            case "POWER_OFF" -> new Action.PowerOff(need(view.scanner(), "scanner"));
            case "POWER_ON" -> new Action.PowerOn(need(view.scanner(), "scanner"));
            case "LOSE" -> new Action.Lose(need(view.scanner(), "scanner"));
            case "CLOSE" -> new Action.Close(need(view.scanner(), "scanner"));
            case "UPLOAD" -> new Action.Upload(need(view.scanner(), "scanner"));
            default -> throw new SimulatorException(
                    Code.UNSUPPORTED_OPERATION, "there is no such action");
        };
        if (fields(view) != fields(view(action))) {
            throw new SimulatorException(
                    Code.INVALID_REQUEST, "the action has a field that does not belong to it");
        }
        return action;
    }

    private static Forgery forgery(String name) {
        for (Forgery forgery : Forgery.values()) {
            if (forgery.name().equals(name)) {
                return forgery;
            }
        }
        throw new SimulatorException(Code.INVALID_REQUEST, "there is no such forgery");
    }

    private static long fields(ActionView view) {
        return Stream.of(view.scanner(), view.ticket(), view.group(), view.from(), view.message(),
                view.to(), view.actions(), view.forgery()).filter(Objects::nonNull).count();
    }

    private static <T> T need(T value, String field) {
        if (value == null) {
            throw new SimulatorException(
                    Code.INVALID_REQUEST, "the action needs the field " + field);
        }
        return value;
    }
}
