package splittheline.core.scanner;

import splittheline.core.Bytes;

/** Something a volunteer, a camera or a simulator asks one device to do. */
public sealed interface Command {
    /** Begin the event, given the issuer's signed start record. */
    record Start(Bytes startRecord) implements Command {}

    record Admit(Bytes ticket) implements Command {}

    /** Ask to receive a group from the device that is thought to hold it. */
    record Request(long group, int source) implements Command {}

    /** Give a group up to the spare that signed this request. Cannot be undone. */
    record Export(Bytes request) implements Command {}

    record Import(Bytes grantChain) implements Command {}

    record Acknowledge(Bytes receipt) implements Command {}

    /** Finish the event on this device. Cannot be undone. */
    record Close() implements Command {}
}
