package splittheline.core.scanner;

/** Where one device is in the life of its event. It only moves forward. */
public enum Phase {
    /** Enrolled. Holds its first groups but may not act yet. */
    READY,
    OPEN,
    /** Finished here for good. What this device still held is not given to anyone. */
    CLOSED
}
