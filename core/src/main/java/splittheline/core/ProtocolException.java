package splittheline.core;

/** Input was rejected. Nothing may be changed or displayed on the strength of it. */
public final class ProtocolException extends Exception {
    private static final long serialVersionUID = 1L;

    public enum Reason {
        BAD_LENGTH,
        BAD_COUNT,
        BAD_VERSION,
        BAD_TYPE,
        BAD_HOP,
        BAD_PADDING,
        BAD_PARENT,
        BAD_SIGNATURE_ENCODING,
        BAD_SIGNATURE,
        UNKNOWN_DEVICE,
        UNSUITABLE_KEY,
        WRONG_MANIFEST,
        WRONG_GROUP,
        WRONG_SOURCE,
        REPEATED_HOLDER,
        USED_BIT_CLEARED
    }

    private final Reason reason;

    public ProtocolException(Reason reason) {
        super(reason.name());
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
