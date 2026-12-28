package splittheline.core;

/**
 * The first two bytes of every signed record: the protocol version, then the record type. Both are
 * covered by the signature, so a record of one type cannot be passed off as another.
 *
 * <p>These values are fixed for version 1. Only the transfer grant is implemented so far.
 */
public final class WireProtocol {
    public static final int VERSION = 0x01;

    public static final int TICKET = 0x01;
    public static final int TRANSFER_REQUEST = 0x02;
    public static final int TRANSFER_GRANT = 0x03;
    public static final int ACKNOWLEDGEMENT_RECEIPT = 0x04;

    private WireProtocol() {}
}
