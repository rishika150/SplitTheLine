package splittheline.simulator;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import splittheline.core.Bytes;
import splittheline.core.Device;
import splittheline.core.EventManifest;
import splittheline.core.EventStart;
import splittheline.core.ProtocolException;
import splittheline.core.RecordSigner;
import splittheline.core.SignedManifest;
import splittheline.core.Ticket;
import splittheline.core.TicketGroup;

/**
 * A made-up event and its organizer's side. Every one has an ID and keys of its own, which exist only
 * in memory. Scanners A to D hold two groups each, and E and F are spares.
 */
final class SyntheticEvent {
    static final String NAME = "North Lawn Fest";
    static final int TICKETS = 1_000;
    static final int SCANNERS = 4;
    static final int SPARES = 2;
    static final int MAX_TRANSFERS = 2;

    private static final int GROUPS_PER_SCANNER = 2;
    /**
     * Part of the story and not of any decision. A is about to go dark, which is why it hands over to
     * E. The other batteries play no part.
     */
    private static final Map<Integer, Integer> SIMULATED_BATTERIES = Map.of(1, 2, 5, 86);

    private final KeyPair issuer = newKeyPair();
    private final Map<Integer, KeyPair> devices = new HashMap<>();
    /** A copied ticket is the same ticket, so each one is issued once. */
    private final Map<Long, Bytes> tickets = new HashMap<>();
    private final EventManifest manifest;
    private final Bytes signedManifest;
    private final Bytes start;

    SyntheticEvent() {
        List<Device> enrolled = new ArrayList<>();
        for (int id = 1; id <= SCANNERS + SPARES; id++) {
            devices.put(id, newKeyPair());
            enrolled.add(new Device(id,
                    id <= SCANNERS ? Device.Role.SCANNER : Device.Role.SPARE, keyOf(id)));
        }
        List<TicketGroup> groups = new ArrayList<>();
        for (int index = 0; index < SCANNERS * GROUPS_PER_SCANNER; index++) {
            groups.add(TicketGroup.of(index, String.format(Locale.ROOT, "Blue %02d", index + 1),
                    index / GROUPS_PER_SCANNER + 1, TICKETS));
        }
        try {
            manifest = EventManifest.create(UUID.randomUUID(), TICKETS, MAX_TRANSFERS,
                    issuer.getPublic(), enrolled, groups);
            signedManifest = Bytes.of(SignedManifest.sign(manifest, issuerSigner()).encoded());
            start = Bytes.of(EventStart.create(manifest, issuerSigner()).encoded());
        } catch (GeneralSecurityException | ProtocolException e) {
            throw new IllegalStateException("cannot create the event", e);
        }
    }

    EventManifest manifest() {
        return manifest;
    }

    Bytes signedManifest() {
        return signedManifest;
    }

    Bytes start() {
        return start;
    }

    PublicKey issuerKey() {
        return issuer.getPublic();
    }

    PublicKey keyOf(int device) {
        return devices.get(device).getPublic();
    }

    RecordSigner signerOf(int device) {
        return RecordSigner.with(devices.get(device).getPrivate());
    }

    Bytes ticket(long number) {
        return tickets.computeIfAbsent(number, n -> {
            try {
                return Bytes.of(Ticket.issue(manifest, n, issuerSigner()).encoded());
            } catch (GeneralSecurityException | ProtocolException e) {
                throw new IllegalStateException("cannot issue a ticket", e);
            }
        });
    }

    /** 1 is A, 2 is B, and so on. */
    static String nameOf(int device) {
        return String.valueOf((char) ('A' + device - 1));
    }

    /** Null if the scenario does not say. */
    static Integer simulatedBatteryOf(int device) {
        return SIMULATED_BATTERIES.get(device);
    }

    private RecordSigner issuerSigner() {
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
