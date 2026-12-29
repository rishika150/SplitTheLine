package splittheline.organizer;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import splittheline.core.Device;
import splittheline.core.EventManifest;
import splittheline.core.EventStart;
import splittheline.core.ProtocolException;
import splittheline.core.RecordSigner;
import splittheline.core.SignedManifest;
import splittheline.core.Ticket;
import splittheline.core.TicketGroup;

/**
 * A made-up event for real phones: 1,000 tickets in eight lanes, two for each of the scanners A to D,
 * and the spares E and F.
 *
 * <p>The issuer's key exists only in this object. When the program ends nobody can issue anything
 * for the event any more. A device without a phone gets a key that is thrown away, so its lanes
 * exist, and nobody can ever admit to them.
 */
final class FixtureEvent {
    private static final int TICKETS = 1_000;
    private static final int SCANNERS = 4;
    private static final int DEVICES = 6;
    private static final int GROUPS_PER_SCANNER = 2;
    private static final int MAX_TRANSFERS = 2;

    private final KeyPair issuer = newKeyPair();
    private final EventManifest manifest;

    /** @param phones public keys by device, where 1 is A, 2 is B and so on */
    FixtureEvent(Map<Integer, PublicKey> phones) throws ProtocolException {
        List<Device> devices = new ArrayList<>();
        for (int id = 1; id <= DEVICES; id++) {
            PublicKey key = phones.containsKey(id) ? phones.get(id) : newKeyPair().getPublic();
            devices.add(new Device(
                    id, id <= SCANNERS ? Device.Role.SCANNER : Device.Role.SPARE, key));
        }
        List<TicketGroup> groups = new ArrayList<>();
        for (int index = 0; index < SCANNERS * GROUPS_PER_SCANNER; index++) {
            groups.add(TicketGroup.of(index, String.format(Locale.ROOT, "Blue %02d", index + 1),
                    index / GROUPS_PER_SCANNER + 1, TICKETS));
        }
        manifest = EventManifest.create(UUID.randomUUID(), TICKETS, MAX_TRANSFERS,
                issuer.getPublic(), devices, groups);
    }

    /** The device with this letter, or 0 if there is none. */
    static int deviceNamed(String letter) {
        int id = letter.length() == 1 ? letter.charAt(0) - 'A' + 1 : 0;
        return id >= 1 && id <= DEVICES ? id : 0;
    }

    EventManifest manifest() {
        return manifest;
    }

    byte[] signedManifest() throws GeneralSecurityException, ProtocolException {
        return SignedManifest.sign(manifest, signer()).encoded();
    }

    byte[] start() throws GeneralSecurityException, ProtocolException {
        return EventStart.create(manifest, signer()).encoded();
    }

    byte[] ticket(long number) throws GeneralSecurityException, ProtocolException {
        return Ticket.issue(manifest, number, signer()).encoded();
    }

    private RecordSigner signer() {
        return RecordSigner.with(issuer.getPrivate());
    }

    private static KeyPair newKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"));
            return generator.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("cannot generate a key", e);
        }
    }
}
