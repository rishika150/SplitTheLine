package splittheline.simulator;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import splittheline.core.Bytes;
import splittheline.core.EventManifest;
import splittheline.core.Grant;
import splittheline.core.GrantChain;
import splittheline.core.ProtocolException;
import splittheline.core.Receipt;
import splittheline.core.RecordSigner;
import splittheline.core.SignedGrant;
import splittheline.core.Ticket;
import splittheline.core.TransferRequest;

/**
 * Makes the records that {@link Forgery} lists. It has the keys of the made-up event, which exist only
 * in memory, and gives out nothing but finished records. Whether one is accepted is up to the engine of
 * the scanner that it is shown to.
 */
final class Forger {
    private static final int UNKNOWN_DEVICE = 9;
    private static final int FIRST_SPARE = SyntheticEvent.SCANNERS + 1;
    private static final int SECOND_SPARE = SyntheticEvent.SCANNERS + 2;
    private static final byte[] NO_PARENT = new byte[Grant.DIGEST_SIZE];
    private static final byte[] NONE_USED = new byte[Grant.BITMAP_SIZE];

    private final SyntheticEvent event;
    private final SecureRandom random = new SecureRandom();
    /** Made when it is first needed. */
    private SyntheticEvent otherEvent;

    Forger(SyntheticEvent event) {
        this.event = event;
    }

    /** @param number what is on the ticket */
    Bytes ticket(Forgery forgery, long number) {
        return switch (forgery) {
            case TICKET_CHANGED_NUMBER -> {
                byte[] changed = event.ticket(number == 1 ? 2 : number - 1).toByteArray();
                byte[] wanted = event.ticket(number).toByteArray();
                System.arraycopy(wanted, Ticket.SIZE - 4, changed, Ticket.SIZE - 4, 4);
                yield Bytes.of(changed);
            }
            case TICKET_HOMEMADE -> signed(() -> Ticket.issue(
                    event.manifest(), number, event.signerOf(FIRST_SPARE)).encoded());
            case TICKET_OTHER_EVENT -> otherEvent().ticket(number);
            case TICKET_CUT_SHORT -> Bytes.of(
                    Arrays.copyOf(event.ticket(number).toByteArray(), Ticket.SIZE / 2));
            default -> throw new IllegalArgumentException(forgery + " is not a ticket");
        };
    }

    /**
     * @param reader the scanner that it is shown to
     * @param genuine the last grant of the group, or null if there is none
     */
    Bytes code(Forgery forgery, long group, int reader, Bytes genuine) {
        int owner = event.manifest().group(group).owner();
        int spare = reader == FIRST_SPARE ? SECOND_SPARE : FIRST_SPARE;
        int otherSpare = spare == FIRST_SPARE ? SECOND_SPARE : FIRST_SPARE;
        // A grant has to come from somebody else than its reader.
        int sender = owner == reader ? owner % SyntheticEvent.SCANNERS + 1 : owner;
        return switch (forgery) {
            case REQUEST_SIGNED_BY_ANOTHER ->
                    request(event, group, reader, spare, event.signerOf(otherSpare));
            case REQUEST_UNKNOWN_DEVICE ->
                    request(event, group, reader, UNKNOWN_DEVICE, event.signerOf(spare));
            case REQUEST_NOT_A_SPARE -> {
                int scanner = reader == 2 ? 3 : 2;
                yield request(event, group, reader, scanner, event.signerOf(scanner));
            }
            case REQUEST_OTHER_EVENT -> request(
                    otherEvent(), group, reader, spare, otherEvent().signerOf(spare));
            case GRANT_CHANGED_TICKETS -> changed(genuine);
            case GRANT_SIGNED_BY_ANOTHER -> grant(event, group, sender, reader,
                    event.signerOf(sender % SyntheticEvent.SCANNERS + 1));
            case GRANT_NOT_ASKED_FOR ->
                    grant(event, group, sender, reader, event.signerOf(sender));
            case GRANT_WITHOUT_HISTORY ->
                    grant(event, group, spare, reader, event.signerOf(spare));
            case GRANT_OTHER_EVENT ->
                    grant(otherEvent(), group, sender, reader, otherEvent().signerOf(sender));
            case GRANT_IS_A_TICKET -> event.ticket(event.manifest().group(group).firstTicket());
            case RECEIPT_SIGNED_BY_ANOTHER -> signed(() -> Receipt.create(
                    GrantChain.decode(genuine.toByteArray()).last(), event.signerOf(2)).encoded());
            case RECEIPT_UNKNOWN_GRANT -> receipt(event, group, reader, spare);
            case RECEIPT_OTHER_EVENT -> receipt(otherEvent(), group, reader, spare);
            default -> throw new IllegalArgumentException(forgery + " is a ticket");
        };
    }

    private Bytes request(
            SyntheticEvent of, long group, int source, int recipient, RecordSigner signer) {
        return signed(() -> TransferRequest.create(
                of.manifest(), group, source, recipient, nonce(), signer).encoded());
    }

    private Bytes grant(
            SyntheticEvent of, long group, int source, int destination, RecordSigner signer) {
        return signed(() -> GrantChain.of(SignedGrant.sign(
                unsigned(of.manifest(), group, source, destination), signer)).encoded());
    }

    private Bytes receipt(SyntheticEvent of, long group, int source, int recipient) {
        return signed(() -> Receipt.create(
                unsigned(of.manifest(), group, source, recipient), of.signerOf(recipient)).encoded());
    }

    private Grant unsigned(EventManifest manifest, long group, int source, int destination)
            throws ProtocolException {
        return Grant.create(manifest.digest(), group, 1, source, destination, nonce(), NO_PARENT,
                NONE_USED);
    }

    /** Says that no ticket was used, or that the first one was if there was none. */
    private static Bytes changed(Bytes genuine) {
        byte[] bytes = genuine.toByteArray();
        int hops = bytes[0];
        int at = 1;
        for (int hop = 1; hop < hops; hop++) {
            at += Grant.SIZE + 1 + Byte.toUnsignedInt(bytes[at + Grant.SIZE]);
        }
        int bitmap = at + Grant.SIZE - Grant.BITMAP_SIZE;
        byte[] used = Arrays.copyOfRange(bytes, bitmap, bitmap + Grant.BITMAP_SIZE);
        Arrays.fill(bytes, bitmap, bitmap + Grant.BITMAP_SIZE, (byte) 0);
        if (Arrays.equals(used, NONE_USED)) {
            bytes[bitmap] = 1;
        }
        return Bytes.of(bytes);
    }

    private byte[] nonce() {
        byte[] nonce = new byte[Grant.NONCE_SIZE];
        random.nextBytes(nonce);
        return nonce;
    }

    private SyntheticEvent otherEvent() {
        if (otherEvent == null) {
            otherEvent = new SyntheticEvent();
        }
        return otherEvent;
    }

    private interface Signing {
        byte[] run() throws GeneralSecurityException, ProtocolException;
    }

    private static Bytes signed(Signing signing) {
        try {
            return Bytes.of(signing.run());
        } catch (GeneralSecurityException | ProtocolException e) {
            throw new IllegalStateException("cannot make the record", e);
        }
    }
}
