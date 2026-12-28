package splittheline.core;

/**
 * The first two bytes of every signed record: the protocol version, then the record type. Both are
 * covered by the signature, so a record of one type cannot be passed off as another.
 *
 * <p>These values are fixed for version 1.
 */
public final class WireProtocol {
    public static final int VERSION = 0x01;

    public static final int TICKET = 0x01;
    public static final int TRANSFER_REQUEST = 0x02;
    public static final int TRANSFER_GRANT = 0x03;
    public static final int ACKNOWLEDGEMENT_RECEIPT = 0x04;

    // Setup and closing records. The keys that sign these also sign the records above, so they need
    // types of their own.
    public static final int EVENT_MANIFEST = 0x10;
    public static final int EVENT_START = 0x11;
    public static final int FINAL_HEAD = 0x12;

    private WireProtocol() {}
}
