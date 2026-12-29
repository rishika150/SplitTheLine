package splittheline.core;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.IntFunction;

/**
 * A made-up event with its organizer's side: the issuer's key, a signed manifest and tickets.
 * Scanners come first and share the groups evenly in order, then the spares. Keys are generated in
 * this process, never stored, and reused between venues because generating them is slow.
 */
public final class Venue {
    public static final int A = 1;
    public static final int B = 2;
    public static final int E = 5;
    public static final int F = 6;
    /** Tickets 1 to 125, held by A. */
    public static final long BLUE_01 = 0;
    /** Tickets 126 to 250, held by A. */
    public static final long BLUE_02 = 1;

    private static final List<KeyPair> KEYS = new ArrayList<>();

    private final EventManifest manifest;

    public Venue(UUID eventId, long tickets, int scanners, int spares, int maxTransfers) {
        this(eventId, tickets, scanners, spares, maxTransfers, Venue::keyOf);
    }

    /** For devices that keep their own keys, such as phones. */
    public Venue(
            UUID eventId, long tickets, int scanners, int spares, int maxTransfers,
            IntFunction<PublicKey> keys) {
        List<Device> devices = new ArrayList<>();
        for (int id = 1; id <= scanners + spares; id++) {
            Device.Role role = id <= scanners ? Device.Role.SCANNER : Device.Role.SPARE;
            devices.add(new Device(id, role, keys.apply(id)));
        }
        List<TicketGroup> groups = new ArrayList<>();
        long count = TicketGroup.indexOf(tickets) + 1;
        for (long index = 0; index < count; index++) {
            groups.add(TicketGroup.of(index, String.format(Locale.ROOT, "Blue %02d", index + 1),
                    (int) (index * scanners / count) + 1, tickets));
        }
        try {
            manifest = EventManifest.create(
                    eventId, tickets, maxTransfers, issuerKey(), devices, groups);
        } catch (ProtocolException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 1,000 tickets in eight groups. A to D hold two each. E and F are spares. */
    public static Venue northLawn() {
        return new Venue(UUID.randomUUID(), 1_000, 4, 2, 2);
    }

    public EventManifest manifest() {
        return manifest;
    }

    public static PublicKey issuerKey() {
        return key(0).getPublic();
    }

    public static RecordSigner issuer() {
        return signer(0);
    }

    public static PublicKey keyOf(int device) {
        return key(device).getPublic();
    }

    public static RecordSigner signer(int device) {
        return RecordSigner.with(key(device).getPrivate());
    }

    /** For passing on to a child process of the same test. */
    public static PrivateKey privateKey(int device) {
        return key(device).getPrivate();
    }

    public Bytes signedManifest() {
        return bytes(() -> SignedManifest.sign(manifest, issuer()).encoded());
    }

    public Bytes start() {
        return bytes(() -> EventStart.create(manifest, issuer()).encoded());
    }

    public Bytes ticket(long number) {
        return bytes(() -> Ticket.issue(manifest, number, issuer()).encoded());
    }

    private static synchronized KeyPair key(int index) {
        while (KEYS.size() <= index) {
            KEYS.add(SampleEvent.newKeyPair("secp256r1"));
        }
        return KEYS.get(index);
    }

    public interface Signing {
        byte[] run() throws GeneralSecurityException, ProtocolException;
    }

    public static Bytes bytes(Signing signing) {
        try {
            return Bytes.of(signing.run());
        } catch (GeneralSecurityException | ProtocolException e) {
            throw new IllegalStateException(e);
        }
    }
}
