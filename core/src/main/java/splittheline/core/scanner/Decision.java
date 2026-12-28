package splittheline.core.scanner;

import java.util.Optional;
import splittheline.core.Bytes;
import splittheline.core.ProtocolException;
import splittheline.core.TicketGroup;

/**
 * The answer to one command.
 *
 * @param ticket number of an authentic ticket for this event
 * @param group the group concerned. Its label is what an attendee should look for.
 * @param message exact signed bytes to show to the other device
 * @param detail why a message was not accepted
 */
public record Decision(
        Outcome outcome,
        Optional<Long> ticket,
        Optional<TicketGroup> group,
        Optional<Bytes> message,
        Optional<ProtocolException.Reason> detail) {

    static Decision of(Outcome outcome) {
        return new Decision(outcome,
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    static Decision of(Outcome outcome, TicketGroup group) {
        return of(outcome).about(group);
    }

    static Decision of(Outcome outcome, ProtocolException cause) {
        return new Decision(outcome, Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.of(cause.reason()));
    }

    Decision about(TicketGroup group) {
        return new Decision(outcome, ticket, Optional.of(group), message, detail);
    }

    Decision forTicket(long number) {
        return new Decision(outcome, Optional.of(number), group, message, detail);
    }

    Decision showing(byte[] message) {
        return new Decision(outcome, ticket, group, Optional.of(Bytes.of(message)), detail);
    }

    /** Whether a person may be let in. */
    public boolean admits() {
        return outcome == Outcome.ADMITTED;
    }
}
