package splittheline.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.security.PublicKey;
import java.security.interfaces.ECPublicKey;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import splittheline.core.Device.Role;
import splittheline.core.ProtocolException.Reason;

class EventManifestTest {
    private static final UUID EVENT = UUID.fromString("00112233-4455-6677-8899-aabbccddeeff");
    private static final List<Device> DEVICES = List.of(
            new Device(1, Role.SCANNER, Venue.keyOf(1)),
            new Device(2, Role.SCANNER, Venue.keyOf(2)),
            new Device(0xFFFF, Role.SPARE, Venue.keyOf(3)));

    @Test
    void groupsFollowTheTicketCount() throws Exception {
        for (long[] example : new long[][] {{1, 1}, {124, 1}, {125, 1}, {126, 2}, {250, 2}, {251, 3}}) {
            EventManifest manifest = manifest(example[0], groups(example[0]));
            assertEquals(example[1], manifest.groups().size());
            assertEquals(example[0], manifest.group(example[1] - 1).lastTicket());
        }
    }

    @Test
    void ticketsMapToTheirGroupAndPosition() throws Exception {
        EventManifest manifest = manifest(252, groups(252));
        long[][] ticketGroupPosition = {
            {1, 0, 0}, {124, 0, 123}, {125, 0, 124}, {126, 1, 0}, {249, 1, 123}, {250, 1, 124},
            {251, 2, 0}, {252, 2, 1}
        };
        for (long[] expected : ticketGroupPosition) {
            TicketGroup group = manifest.groupOfTicket(expected[0]);
            assertEquals(expected[1], group.index(), "ticket " + expected[0]);
            assertEquals(expected[2], group.positionOf(expected[0]), "ticket " + expected[0]);
        }
        assertEquals(2, manifest.group(2).size());
        for (long outside : new long[] {-1, 0, 253}) {
            assertFalse(manifest.hasTicket(outside));
            assertThrows(IllegalArgumentException.class, () -> manifest.groupOfTicket(outside));
        }
        assertFalse(manifest.hasGroup(-1) || manifest.hasGroup(3));
    }

    /** 100,000 tickets, 18 scanners and 2 spares. */
    @Test
    void theLargestPlannedEventFits() throws Exception {
        EventManifest large = new Venue(EVENT, 100_000, 18, 2, 2).manifest();

        EventManifest decoded = EventManifest.decode(large.encoded());

        assertArrayEquals(large.digest(), decoded.digest());
        assertEquals(800, decoded.groups().size());
        assertEquals(20, decoded.devices().size());
        assertEquals(799, decoded.groupOfTicket(100_000).index());
        assertEquals(125, decoded.group(799).size());
    }

    @Test
    void encodingDoesNotDependOnTheOrderGiven() throws Exception {
        EventManifest expected = manifest(251, groups(251));
        List<Device> devices = new ArrayList<>(DEVICES);
        List<TicketGroup> groups = new ArrayList<>(groups(251));
        Collections.reverse(devices);
        Collections.reverse(groups);

        EventManifest reversed =
                EventManifest.create(EVENT, 251, 2, Venue.issuerKey(), devices, groups);

        assertArrayEquals(expected.encoded(), reversed.encoded());
        assertArrayEquals(expected.digest(), reversed.digest());
        assertArrayEquals(expected.encoded(), EventManifest.decode(expected.encoded()).encoded());
    }

    @Test
    void everyFieldChangesTheDigest() throws Exception {
        byte[] encoded = manifest(251, groups(251)).encoded();
        List<Bytes> digests = new ArrayList<>();
        digests.add(Bytes.of(manifest(251, groups(251)).digest()));
        digests.add(digestOf(new UUID(1, 1), 251, 2, groups(251)));
        digests.add(digestOf(EVENT, 252, 2, groups(252)));
        digests.add(digestOf(EVENT, 251, 1, groups(251)));
        digests.add(digestOf(EVENT, 251, 2, changed(1, group -> owned(group, 2))));
        digests.add(digestOf(EVENT, 251, 2, changed(1, group -> labelled(group, "Red 02"))));
        assertEquals(digests.size(), digests.stream().distinct().count());
        assertEquals(encoded.length, 2 + 16 + 4 + 1 + 65 + 2 + 3 * 68 + 3 * (3 + 7));
    }

    @Test
    void eventFieldsAreChecked() {
        rejected(Reason.BAD_EVENT_ID, () -> digestOf(new UUID(0, 0), 251, 2, groups(251)));
        rejected(Reason.BAD_TICKET_COUNT, () -> digestOf(EVENT, 0, 2, List.of()));
        rejected(Reason.BAD_TICKET_COUNT, () -> digestOf(EVENT, 1_000_001, 2, groups(1_000_001)));
        rejected(Reason.BAD_TRANSFER_LIMIT, () -> digestOf(EVENT, 251, 3, groups(251)));
        rejected(Reason.BAD_TRANSFER_LIMIT, () -> digestOf(EVENT, 251, -1, groups(251)));
    }

    @Test
    void everyGroupNeedsExactlyOneOwner() {
        List<TicketGroup> missing = groups(251).subList(0, 2);
        List<TicketGroup> repeated = new ArrayList<>(groups(251));
        repeated.set(2, labelled(repeated.get(1), "Copy"));
        List<TicketGroup> extra = new ArrayList<>(groups(251));
        extra.add(TicketGroup.of(3, "Extra", 1, 400));

        rejected(Reason.BAD_GROUPS, () -> manifest(251, missing));
        rejected(Reason.BAD_GROUPS, () -> manifest(251, repeated));
        rejected(Reason.BAD_GROUPS, () -> manifest(251, extra));
        rejected(Reason.BAD_OWNER, () -> manifest(251, changed(1, group -> owned(group, 9))));
        rejected(Reason.BAD_OWNER, () -> manifest(251, changed(1, group -> owned(group, 0xFFFF))));
    }

    @Test
    void groupBoundariesCannotOverlapOrLeaveGaps() {
        rejected(Reason.BAD_GROUPS, () -> manifest(251, changed(1,
                group -> new TicketGroup(1, group.label(), group.owner(), 125, 250))));
        rejected(Reason.BAD_GROUPS, () -> manifest(251, changed(0,
                group -> new TicketGroup(0, group.label(), group.owner(), 1, 124))));
        rejected(Reason.BAD_GROUPS, () -> manifest(251, changed(2,
                group -> new TicketGroup(2, group.label(), group.owner(), 251, 375))));
    }

    @Test
    void labelsAreUniqueAndPrintable() throws Exception {
        for (String label : new String[] {
            "", " Blue", "Blue ", "Blue\n02", "Blue\u0000", "Blue 01", "\uD800", "x".repeat(33)
        }) {
            rejected(Reason.BAD_LABEL,
                    () -> manifest(251, changed(1, group -> labelled(group, label))));
        }
        manifest(251, changed(1, group -> labelled(group, "x".repeat(32))));
    }

    @Test
    void devicesAndKeysAreUnique() throws Exception {
        PublicKey offCurve = offCurveKey();
        rejected(Reason.DUPLICATE_DEVICE, () -> withThirdDevice(1, Venue.keyOf(3)));
        rejected(Reason.DUPLICATE_KEY, () -> withThirdDevice(7, Venue.keyOf(1)));
        rejected(Reason.DUPLICATE_KEY, () -> withThirdDevice(7, Venue.issuerKey()));
        rejected(Reason.BAD_KEY, () -> withThirdDevice(7, offCurve));
        rejected(Reason.BAD_KEY, () -> withThirdDevice(7,
                SampleEvent.newKeyPair("secp384r1").getPublic()));
        assertThrows(IllegalArgumentException.class,
                () -> withThirdDevice(0x10000, Venue.keyOf(3)));
    }

    @Test
    void onlyTheEnrolledKeyMatches() throws Exception {
        EventManifest manifest = manifest(251, groups(251));

        assertTrue(manifest.enrolls(1, Venue.keyOf(1)));
        assertFalse(manifest.enrolls(1, Venue.keyOf(2)));
        assertFalse(manifest.enrolls(4, Venue.keyOf(4)));
        assertNull(manifest.keyOf(4));
        assertTrue(manifest.mayHold(1, 0) && manifest.mayHold(0xFFFF, 0));
        assertFalse(manifest.mayHold(2, 0) || manifest.mayHold(4, 0));
    }

    @Test
    void damagedEncodingsAreRejected() throws Exception {
        byte[] encoded = manifest(251, groups(251)).encoded();
        for (int size = 0; size < encoded.length; size++) {
            byte[] truncated = Arrays.copyOf(encoded, size);
            assertThrows(ProtocolException.class, () -> EventManifest.decode(truncated));
        }
        rejected(Reason.BAD_LENGTH,
                () -> EventManifest.decode(Arrays.copyOf(encoded, encoded.length + 1)));
        rejected(Reason.BAD_ROLE, () -> EventManifest.decode(with(encoded, 92, 3)));
        rejected(Reason.BAD_KEY, () -> EventManifest.decode(with(encoded, 87, encoded[87] ^ 1)));
        rejected(Reason.BAD_TYPE,
                () -> EventManifest.decode(with(encoded, 1, WireProtocol.TICKET)));
        // Devices in descending order carry the same meaning, but there is only one encoding.
        byte[] swapped = encoded.clone();
        System.arraycopy(encoded, 90, swapped, 90 + 68, 68);
        System.arraycopy(encoded, 90 + 68, swapped, 90, 68);
        rejected(Reason.BAD_ENCODING, () -> EventManifest.decode(swapped));
        // An overlong UTF-8 form of a character in a label.
        byte[] overlong = encoded.clone();
        overlong[encoded.length - 2] = (byte) 0xC0;
        overlong[encoded.length - 1] = (byte) 0xB1;
        rejected(Reason.BAD_LABEL, () -> EventManifest.decode(overlong));
    }

    @Test
    void onlyTheTrustedIssuerIsAccepted() throws Exception {
        EventManifest manifest = manifest(251, groups(251));
        SignedManifest signed = SignedManifest.sign(manifest, Venue.issuer());

        SignedManifest.decode(signed.encoded()).verify(Venue.issuerKey());
        rejected(Reason.BAD_KEY, () -> signed.verify(Venue.keyOf(1)));
        SignedManifest forged = SignedManifest.sign(manifest, Venue.signer(1));
        rejected(Reason.BAD_SIGNATURE, () -> forged.verify(Venue.issuerKey()));
    }

    @Test
    void publicKeysKeepTheirLeadingZeros() throws Exception {
        for (int i = 0; i < 600; i++) {
            PublicKey key = SampleEvent.newKeyPair("secp256r1").getPublic();
            byte[] encoded = EcdsaP256.encodePublicKey(key);
            assertEquals(65, encoded.length);
            assertEquals(((ECPublicKey) key).getW(),
                    ((ECPublicKey) EcdsaP256.decodePublicKey(encoded)).getW());
        }
    }

    private static PublicKey offCurveKey() throws Exception {
        ECPublicKey key = (ECPublicKey) Venue.keyOf(3);
        BigInteger y = key.getW().getAffineY().flipBit(0);
        return java.security.KeyFactory.getInstance("EC").generatePublic(
                new java.security.spec.ECPublicKeySpec(
                        new java.security.spec.ECPoint(key.getW().getAffineX(), y),
                        key.getParams()));
    }

    private static EventManifest withThirdDevice(int id, PublicKey key) throws ProtocolException {
        List<Device> devices = new ArrayList<>(DEVICES.subList(0, 2));
        devices.add(new Device(id, Role.SPARE, key));
        return EventManifest.create(EVENT, 251, 2, Venue.issuerKey(), devices, groups(251));
    }

    private static EventManifest manifest(long tickets, List<TicketGroup> groups)
            throws ProtocolException {
        return EventManifest.create(EVENT, tickets, 2, Venue.issuerKey(), DEVICES, groups);
    }

    private static Bytes digestOf(UUID event, long tickets, int transfers, List<TicketGroup> groups)
            throws ProtocolException {
        return Bytes.of(EventManifest.create(
                event, tickets, transfers, Venue.issuerKey(), DEVICES, groups).digest());
    }

    private static List<TicketGroup> groups(long tickets) {
        List<TicketGroup> groups = new ArrayList<>();
        for (long index = 0; index * 125 < tickets; index++) {
            groups.add(TicketGroup.of(index, "Blue 0" + (index + 1), 1, tickets));
        }
        return groups;
    }

    private static List<TicketGroup> changed(int index, UnaryOperator<TicketGroup> change) {
        List<TicketGroup> groups = groups(251);
        groups.set(index, change.apply(groups.get(index)));
        return groups;
    }

    private static TicketGroup owned(TicketGroup group, int owner) {
        return new TicketGroup(
                group.index(), group.label(), owner, group.firstTicket(), group.lastTicket());
    }

    private static TicketGroup labelled(TicketGroup group, String label) {
        return new TicketGroup(
                group.index(), label, group.owner(), group.firstTicket(), group.lastTicket());
    }

    private static byte[] with(byte[] bytes, int at, int value) {
        byte[] changed = bytes.clone();
        changed[at] = (byte) value;
        return changed;
    }

    private static void rejected(Reason reason, Executable action) {
        assertEquals(reason, assertThrows(ProtocolException.class, action).reason());
    }
}
