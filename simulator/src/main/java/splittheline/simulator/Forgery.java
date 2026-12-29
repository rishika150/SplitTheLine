package splittheline.simulator;

import splittheline.core.Bytes;

/**
 * Records that no honest device or organizer would make. The list is fixed. A client can only name one
 * of them, and the simulator makes it from the keys and records of its own made-up event.
 */
public enum Forgery {
    /** A genuine ticket on which another number was written. */
    TICKET_CHANGED_NUMBER(Kind.TICKET, false),
    /** Complete and well-formed, but signed with a scanner's key and not the organizer's. */
    TICKET_HOMEMADE(Kind.TICKET, false),
    /** Genuine, for another event. */
    TICKET_OTHER_EVENT(Kind.TICKET, false),
    TICKET_CUT_SHORT(Kind.TICKET, false),

    /** Names one spare and is signed by the other. */
    REQUEST_SIGNED_BY_ANOTHER(Kind.REQUEST, false),
    REQUEST_UNKNOWN_DEVICE(Kind.REQUEST, false),
    /** An enrolled scanner asks that is not a spare. */
    REQUEST_NOT_A_SPARE(Kind.REQUEST, false),
    REQUEST_OTHER_EVENT(Kind.REQUEST, false),

    /** The genuine grant, with other used tickets in it. */
    GRANT_CHANGED_TICKETS(Kind.GRANT, true),
    GRANT_SIGNED_BY_ANOTHER(Kind.GRANT, false),
    /** Signed by the holder itself, but it answers no request that was made. */
    GRANT_NOT_ASKED_FOR(Kind.GRANT, false),
    /** From a spare that shows no grant of its own. */
    GRANT_WITHOUT_HISTORY(Kind.GRANT, false),
    GRANT_OTHER_EVENT(Kind.GRANT, false),
    /** A ticket that is shown to a scanner that expects a grant. */
    GRANT_IS_A_TICKET(Kind.GRANT, false),

    /** For the genuine grant, but signed by somebody who did not receive it. */
    RECEIPT_SIGNED_BY_ANOTHER(Kind.RECEIPT, true),
    /** Properly signed, for a grant that was never issued. */
    RECEIPT_UNKNOWN_GRANT(Kind.RECEIPT, false),
    RECEIPT_OTHER_EVENT(Kind.RECEIPT, false);

    /** What it is shown as. */
    public enum Kind { TICKET, REQUEST, GRANT, RECEIPT }

    private final Kind kind;
    private final boolean needsGrant;

    Forgery(Kind kind, boolean needsGrant) {
        this.kind = kind;
        this.needsGrant = needsGrant;
    }

    public Kind kind() {
        return kind;
    }

    /** Whether it is made from a genuine grant, which has to exist then. */
    boolean needsGrant() {
        return needsGrant;
    }

    /**
     * One that was shown to a scanner.
     *
     * @param shownBy sequence of the trace event in which it was shown
     */
    record Shown(Forgery forgery, int scanner, Bytes bytes, int step, int shownBy) {}
}
