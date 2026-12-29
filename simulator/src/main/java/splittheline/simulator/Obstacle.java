package splittheline.simulator;

/**
 * Why something cannot be done in the simulated world at the moment. This is about batteries, screens
 * and cables. Whether a ticket or a transfer is acceptable is for the scanner to decide.
 */
public enum Obstacle {
    SCANNER_OFF("the scanner is powered off"),
    SCANNER_LOST("the scanner is lost"),
    SCANNER_RUNNING("the scanner is already running"),
    ALREADY_DISCONNECTED("the scanner is already disconnected from the server"),
    ALREADY_CONNECTED("the scanner is already connected to the server"),
    NOT_CONNECTED("the scanner is disconnected from the server"),
    SENDER_CANNOT_SHOW("the sender cannot show this message, and nobody has a copy of it"),
    RECIPIENT_CANNOT_READ("the scanner that should read it is not running"),
    SAME_SCANNER("a scanner cannot read its own screen"),
    REQUEST_NOT_READ("the scanner has not read this request since it was started"),
    NOT_A_REQUEST("only a request can be answered with a transfer"),
    NO_GRANT_YET("there is no genuine grant of this group that could be changed"),
    GRANT_ACCEPTED_ALREADY("this scanner has accepted a genuine grant of this group, and another one"
            + " would be a conflict");

    private final String explanation;

    Obstacle(String explanation) {
        this.explanation = explanation;
    }

    String explanation() {
        return explanation;
    }
}
