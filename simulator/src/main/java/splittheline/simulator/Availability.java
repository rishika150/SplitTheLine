package splittheline.simulator;

import splittheline.core.TicketGroup;
import splittheline.simulator.StepRecord.Observed;
import splittheline.simulator.VirtualScanner.Power;

/**
 * Whether anybody can admit the tickets of a group, and if not, whether that can still change. It follows
 * from who holds the group by the scanners' own records, which scanners are still there, and whether the
 * grant that is on its way can still be shown to somebody.
 *
 * <p>This is an outsider's judgement about the simulated world. No scanner can know it, and it says
 * nothing about safety. A group that has stopped for good is as safe as a group can be.
 */
record Availability(State state, Cause cause) {
    enum State {
        AVAILABLE,
        /** Nobody can admit now, and something can be done about it. */
        PAUSED,
        /** Nobody can ever admit again. Its permission has gone with a scanner that is lost. */
        STOPPED,
        CLOSED
    }

    enum Cause {
        NOT_OPEN,
        HOLDER_OFF,
        /** The holder took the group and its records along. */
        HOLDER_LOST,
        /** The grant is there to be shown and read. */
        GRANT_ON_ITS_WAY,
        SENDER_OFF,
        RECIPIENT_OFF,
        /** The sender is lost, and nobody had read the grant. */
        GRANT_LOST,
        /** The grant is for this one scanner, and it is lost. */
        RECIPIENT_LOST
    }

    /** @param holder the scanner whose own records say that it holds the group, or null */
    static Availability of(StepRecord record, TicketGroup group, Integer holder) {
        return holder == null ? inTransit(record, group) : held(record.scanners().get(holder));
    }

    private static Availability held(Observed holder) {
        return switch (holder.power()) {
            case LOST -> new Availability(State.STOPPED, Cause.HOLDER_LOST);
            case OFF -> new Availability(State.PAUSED, Cause.HOLDER_OFF);
            case RUNNING -> switch (holder.snapshot().phase()) {
                case OPEN -> new Availability(State.AVAILABLE, null);
                case CLOSED -> new Availability(State.CLOSED, null);
                case READY -> new Availability(State.PAUSED, Cause.NOT_OPEN);
            };
        };
    }

    private static Availability inTransit(StepRecord record, TicketGroup group) {
        Message grant = record.messages().stream()
                .filter(message -> message.type() == Message.Type.GRANT
                        && message.group() == group.index())
                .reduce((earlier, later) -> later).orElseThrow();
        Power sender = record.scanners().get(grant.from()).power();
        Power recipient = record.scanners().get(grant.to()).power();
        if (recipient == Power.LOST) {
            return new Availability(State.STOPPED, Cause.RECIPIENT_LOST);
        }
        // Whoever has read a code may have kept a picture of it, so it does not need its sender.
        if (sender == Power.LOST && !grant.wasRead()) {
            return new Availability(State.STOPPED, Cause.GRANT_LOST);
        }
        if (recipient == Power.OFF) {
            return new Availability(State.PAUSED, Cause.RECIPIENT_OFF);
        }
        if (sender == Power.OFF && !grant.wasRead()) {
            return new Availability(State.PAUSED, Cause.SENDER_OFF);
        }
        return new Availability(State.PAUSED, Cause.GRANT_ON_ITS_WAY);
    }
}
