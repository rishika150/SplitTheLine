package splittheline.core.scanner;

/** What a device decided. It speaks for this device's own records and never for another device. */
public enum Outcome {
    ENROLLED(Kind.DONE),
    OPENED(Kind.DONE),
    /** The only outcome on which a person may be let in. */
    ADMITTED(Kind.DONE),
    REQUESTED(Kind.DONE),
    EXPORTED(Kind.DONE),
    IMPORTED(Kind.DONE),
    ACKNOWLEDGED(Kind.DONE),
    CLOSED(Kind.DONE),

    ALREADY_ENROLLED(Kind.REPEATED),
    ALREADY_OPEN(Kind.REPEATED),
    ALREADY_REQUESTED(Kind.REPEATED),
    ALREADY_EXPORTED(Kind.REPEATED),
    ALREADY_IMPORTED(Kind.REPEATED),
    ALREADY_ACKNOWLEDGED(Kind.REPEATED),
    ALREADY_CLOSED(Kind.REPEATED),

    /** The ticket was used before, here or on a device that held the group earlier. */
    ALREADY_ADMITTED(Kind.REFUSED),
    INVALID_TICKET(Kind.REFUSED),
    /** The ticket or message names another manifest. */
    WRONG_EVENT(Kind.REFUSED),
    /** This device has never held the group. Follow the label, wherever its sign is now. */
    WRONG_GROUP(Kind.REFUSED),
    /** This device has asked for the group, or has given it up and has no receipt yet. */
    TRANSFER_PENDING(Kind.REFUSED),
    /** This device gave the group up, and the recipient has confirmed that it arrived. */
    AUTHORITY_TRANSFERRED(Kind.REFUSED),

    EVENT_NOT_OPEN(Kind.REFUSED),
    EVENT_CLOSED(Kind.REFUSED),
    /** A grant may already be on its way here, so this device has to stay available. */
    REQUEST_OUTSTANDING(Kind.REFUSED),

    /** The message is malformed, wrongly signed or breaks a protocol rule. */
    INVALID_MESSAGE(Kind.REFUSED),
    /** A valid message for some other device. */
    NOT_FOR_THIS_DEVICE(Kind.REFUSED),
    NOT_HOLDER(Kind.REFUSED),
    /** This device cannot receive groups, or the named source can never hold this one. */
    NOT_ELIGIBLE(Kind.REFUSED),
    /** A device that has held a group cannot receive it again. */
    PRIOR_HOLDER(Kind.REFUSED),
    TRANSFER_LIMIT_REACHED(Kind.REFUSED),
    NOT_REQUESTED(Kind.REFUSED),
    WRONG_NONCE(Kind.REFUSED),
    /** Validly signed, but contradicts the grant accepted earlier. Kept as evidence. */
    CONFLICTING_GRANT(Kind.REFUSED),
    /** A receipt for a grant that this device did not issue. */
    UNKNOWN_GRANT(Kind.REFUSED),

    /** The store belongs to another event or device. */
    OTHER_ENROLLMENT(Kind.REFUSED),
    INVALID_MANIFEST(Kind.REFUSED),
    /** The manifest does not enroll this device with this key. */
    NOT_ENROLLED(Kind.REFUSED),

    /** The new signature is missing or does not verify. Nothing was stored. */
    SIGNING_FAILED(Kind.FAILED),
    /** Nothing was stored. Trying again is safe. */
    STORAGE_FAILURE(Kind.FAILED),
    /** It may have been stored. Never let anyone in on this. A supervisor has to check. */
    OUTCOME_UNCERTAIN(Kind.FAILED);

    public enum Kind {
        /** Committed just now. */
        DONE,
        /** Committed earlier. Nothing changed, and the saved message is returned again. */
        REPEATED,
        REFUSED,
        FAILED
    }

    private final Kind kind;

    Outcome(Kind kind) {
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
