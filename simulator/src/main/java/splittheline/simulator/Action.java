package splittheline.simulator;

/**
 * Something the person running a simulation does to it. Scanners and groups go by the names printed
 * on them, and messages by the ID they were given when they were created, so a recorded sequence of
 * actions means the same in any run.
 */
public sealed interface Action {
    /** Hands the issuer's start record to every scanner. Every run begins with it. */
    record OpenEvent() implements Action {}

    record Scan(String scanner, long ticket) implements Action {}

    /** The scanner asks to receive a group from another one. */
    record RequestTransfer(String scanner, String group, String from) implements Action {}

    /** The scanner gives a group up, in answer to a request that it has read. */
    record CommitTransfer(String scanner, String message) implements Action {}

    /**
     * Shows a scanner a record that is not genuine. The group is what a code is about, and null for a
     * ticket. The ticket is the number on it, and null for a code.
     */
    record ShowForged(String scanner, Forgery forgery, String group, Long ticket)
            implements Action {}

    /** One scanner's code is shown to another one's camera. Null means the intended recipient. */
    record Deliver(String message, String to) implements Action {}

    /** The code is shown, but nobody reads it. */
    record Drop(String message) implements Action {}

    /** The code will be shown by itself, after this many further actions. */
    record Delay(String message, int actions) implements Action {}

    /** Cuts the scanner off from the venue server. Scanners can still read each other's codes. */
    record Disconnect(String scanner) implements Action {}

    record Reconnect(String scanner) implements Action {}

    /** Ends the scanner's process and starts it again on the same storage. */
    record Restart(String scanner) implements Action {}

    record PowerOff(String scanner) implements Action {}

    /** Starts a scanner that was powered off, on the storage it had. */
    record PowerOn(String scanner) implements Action {}

    /** The scanner and its storage are gone for good. */
    record Lose(String scanner) implements Action {}

    /** The scanner finishes the event. */
    record Close(String scanner) implements Action {}

    /** The scanner sends the server whatever part of its journal the server does not have. */
    record Upload(String scanner) implements Action {}
}
