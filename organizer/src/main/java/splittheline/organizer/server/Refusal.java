package splittheline.organizer.server;

import org.springframework.http.HttpStatus;

/** A request that is understood and not carried out. The code is stable, the message is for developers. */
final class Refusal extends RuntimeException {
    private static final long serialVersionUID = 1L;

    enum Code {
        INVALID_REQUEST(HttpStatus.BAD_REQUEST),
        /** A picture without a code that can be read. */
        NO_CODE_FOUND(HttpStatus.UNPROCESSABLE_CONTENT),
        /** The code or file is not what is needed here. */
        WRONG_CONTENT(HttpStatus.UNPROCESSABLE_CONTENT),
        NOT_SIGNED_IN(HttpStatus.UNAUTHORIZED),
        WRONG_CREDENTIALS(HttpStatus.UNAUTHORIZED),
        NOT_ALLOWED(HttpStatus.FORBIDDEN),
        /** Also for what belongs to somebody else. */
        NOT_FOUND(HttpStatus.NOT_FOUND),
        /** Not possible in this phase of the event. */
        WRONG_PHASE(HttpStatus.CONFLICT),
        ALREADY_SET_UP(HttpStatus.CONFLICT),
        PHONE_ALREADY_REGISTERED(HttpStatus.CONFLICT),
        PHONES_MISSING(HttpStatus.CONFLICT),
        PHONES_NOT_READY(HttpStatus.CONFLICT),
        NOT_RECONCILED(HttpStatus.CONFLICT),
        /** The saved export is not what the event looks like now. */
        EXPORT_OUT_OF_DATE(HttpStatus.CONFLICT),
        TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE),
        TOO_MANY_ATTEMPTS(HttpStatus.TOO_MANY_REQUESTS);

        final HttpStatus status;

        Code(HttpStatus status) {
            this.status = status;
        }
    }

    private final Code code;
    private final String reason;

    Refusal(Code code, String message) {
        this(code, null, message);
    }

    Refusal(Code code, String reason, String message) {
        super(message);
        this.code = code;
        this.reason = reason;
    }

    Code code() {
        return code;
    }

    /** More precise than the code, or null. */
    String reason() {
        return reason;
    }
}
