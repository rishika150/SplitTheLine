package splittheline.core;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import splittheline.core.ProtocolException.Reason;

/**
 * Everything the organizer fixes before an event opens. Each manifest has exactly one encoding, and
 * the digest of that encoding is what every other record names.
 *
 * <pre>
 * size field
 *    1 version
 *    1 type, {@link WireProtocol#EVENT_MANIFEST}
 *   16 event ID
 *    4 ticket count
 *    1 maximum transfers of one group, 0 to 2
 *   65 event issuer's public key
 *    2 device count
 *      per device, by ascending ID: 2 ID, 1 role, 65 public key
 *      per group, in order: 2 first owner, 1 label size, label in UTF-8
 * </pre>
 *
 * The number of groups follows from the ticket count, so a gap or an overlap cannot be encoded.
 */
public final class EventManifest {
    /** A sanity bound, ten times the largest planned event. */
    public static final long MAX_TICKETS = 1_000_000;
    public static final int MAX_LABEL_SIZE = 32;

    private static final int FIXED_SIZE = 2 + 16 + 4 + 1 + EcdsaP256.PUBLIC_KEY_SIZE + 2;
    private static final int DEVICE_SIZE = 2 + 1 + EcdsaP256.PUBLIC_KEY_SIZE;

    private final UUID eventId;
    private final long ticketCount;
    private final int maxTransfers;
    private final PublicKey issuerKey;
    private final Map<Integer, Device> devices;
    private final List<TicketGroup> groups;
    private final byte[] encoded;
    private final byte[] digest;

    private EventManifest(
            UUID eventId,
            long ticketCount,
            int maxTransfers,
            PublicKey issuerKey,
            Map<Integer, Device> devices,
            List<TicketGroup> groups)
            throws ProtocolException {
        this.eventId = eventId;
        this.ticketCount = ticketCount;
        this.maxTransfers = maxTransfers;
        this.issuerKey = issuerKey;
        this.devices = devices;
        this.groups = groups;
        this.encoded = encode();
        this.digest = Wire.sha256(encoded);
    }

    /** Devices and groups may be given in any order. The result does not depend on it. */
    public static EventManifest create(
            UUID eventId,
            long ticketCount,
            int maxTransfers,
            PublicKey issuerKey,
            Collection<Device> devices,
            Collection<TicketGroup> groups)
            throws ProtocolException {
        Wire.require(!eventId.equals(new UUID(0, 0)), Reason.BAD_EVENT_ID);
        Wire.require(ticketCount >= 1 && ticketCount <= MAX_TICKETS, Reason.BAD_TICKET_COUNT);
        Wire.require(maxTransfers >= 0 && maxTransfers <= Grant.MAX_HOPS,
                Reason.BAD_TRANSFER_LIMIT);
        Map<Integer, Device> byId = checkedDevices(issuerKey, devices);
        return new EventManifest(eventId, ticketCount, maxTransfers, issuerKey, byId,
                checkedGroups(ticketCount, groups, byId));
    }

    private static Map<Integer, Device> checkedDevices(
            PublicKey issuerKey, Collection<Device> devices) throws ProtocolException {
        Map<Integer, Device> byId = new TreeMap<>();
        Set<Bytes> keys = new HashSet<>();
        keys.add(Bytes.of(EcdsaP256.encodePublicKey(issuerKey)));
        for (Device device : devices) {
            Wire.requireUnsigned(device.id(), 16);
            Wire.require(byId.put(device.id(), device) == null, Reason.DUPLICATE_DEVICE);
            Wire.require(keys.add(Bytes.of(EcdsaP256.encodePublicKey(device.key()))),
                    Reason.DUPLICATE_KEY);
        }
        return byId;
    }

    private static List<TicketGroup> checkedGroups(
            long ticketCount, Collection<TicketGroup> groups, Map<Integer, Device> devices)
            throws ProtocolException {
        List<TicketGroup> ordered = new ArrayList<>(groups);
        ordered.sort(Comparator.comparingLong(TicketGroup::index));
        Wire.require(ordered.size() == TicketGroup.indexOf(ticketCount) + 1, Reason.BAD_GROUPS);
        Set<String> labels = new HashSet<>();
        for (int index = 0; index < ordered.size(); index++) {
            TicketGroup group = ordered.get(index);
            Wire.require(group.equals(
                            TicketGroup.of(index, group.label(), group.owner(), ticketCount)),
                    Reason.BAD_GROUPS);
            Wire.require(labels.add(group.label()), Reason.BAD_LABEL);
            Device owner = devices.get(group.owner());
            Wire.require(owner != null && owner.role() == Device.Role.SCANNER, Reason.BAD_OWNER);
        }
        return Collections.unmodifiableList(ordered);
    }

    public static EventManifest decode(byte[] encoded) throws ProtocolException {
        ByteBuffer in = ByteBuffer.wrap(encoded);
        EventManifest manifest = read(in);
        Wire.require(!in.hasRemaining(), Reason.BAD_LENGTH);
        return manifest;
    }

    /** Reads one manifest and leaves the buffer after it. */
    static EventManifest read(ByteBuffer in) throws ProtocolException {
        int start = in.position();
        Wire.requireHeader(Wire.take(in, Wire.HEADER_SIZE), WireProtocol.EVENT_MANIFEST);
        Wire.require(in.remaining() >= FIXED_SIZE - Wire.HEADER_SIZE, Reason.BAD_LENGTH);
        UUID eventId = new UUID(in.getLong(), in.getLong());
        long ticketCount = Integer.toUnsignedLong(in.getInt());
        Wire.require(ticketCount >= 1 && ticketCount <= MAX_TICKETS, Reason.BAD_TICKET_COUNT);
        int maxTransfers = Byte.toUnsignedInt(in.get());
        PublicKey issuerKey =
                EcdsaP256.decodePublicKey(Wire.take(in, EcdsaP256.PUBLIC_KEY_SIZE));

        List<Device> devices = new ArrayList<>();
        for (int left = Short.toUnsignedInt(in.getShort()); left > 0; left--) {
            Wire.require(in.remaining() >= DEVICE_SIZE, Reason.BAD_LENGTH);
            devices.add(new Device(Short.toUnsignedInt(in.getShort()), Device.Role.of(in.get()),
                    EcdsaP256.decodePublicKey(Wire.take(in, EcdsaP256.PUBLIC_KEY_SIZE))));
        }
        List<TicketGroup> groups = new ArrayList<>();
        for (long index = 0; index <= TicketGroup.indexOf(ticketCount); index++) {
            int owner = Short.toUnsignedInt(ByteBuffer.wrap(Wire.take(in, 2)).getShort());
            int labelSize = Byte.toUnsignedInt(Wire.take(in, 1)[0]);
            groups.add(TicketGroup.of(
                    index, decodeLabel(Wire.take(in, labelSize)), owner, ticketCount));
        }

        EventManifest manifest =
                create(eventId, ticketCount, maxTransfers, issuerKey, devices, groups);
        // Anything this class would have written differently is not the canonical encoding.
        byte[] read = Arrays.copyOfRange(in.array(), start, in.position());
        Wire.require(Arrays.equals(read, manifest.encoded), Reason.BAD_ENCODING);
        return manifest;
    }

    private byte[] encode() throws ProtocolException {
        List<byte[]> labels = new ArrayList<>();
        int size = FIXED_SIZE + devices.size() * DEVICE_SIZE;
        for (TicketGroup group : groups) {
            byte[] label = encodeLabel(group.label());
            labels.add(label);
            size += 2 + 1 + label.length;
        }
        ByteBuffer out = Wire.newRecord(size, WireProtocol.EVENT_MANIFEST)
                .putLong(eventId.getMostSignificantBits())
                .putLong(eventId.getLeastSignificantBits())
                .putInt((int) ticketCount)
                .put((byte) maxTransfers)
                .put(EcdsaP256.encodePublicKey(issuerKey))
                .putShort((short) devices.size());
        for (Device device : devices.values()) {
            out.putShort((short) device.id())
                    .put((byte) device.role().code())
                    .put(EcdsaP256.encodePublicKey(device.key()));
        }
        for (int i = 0; i < labels.size(); i++) {
            out.putShort((short) groups.get(i).owner())
                    .put((byte) labels.get(i).length)
                    .put(labels.get(i));
        }
        return out.array();
    }

    private static byte[] encodeLabel(String label) throws ProtocolException {
        Wire.require(!label.isEmpty() && label.equals(label.trim())
                && label.chars().noneMatch(Character::isISOControl), Reason.BAD_LABEL);
        try {
            ByteBuffer utf8 = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(label));
            Wire.require(utf8.remaining() <= MAX_LABEL_SIZE, Reason.BAD_LABEL);
            return Wire.take(utf8, utf8.remaining());
        } catch (CharacterCodingException e) {
            throw new ProtocolException(Reason.BAD_LABEL);
        }
    }

    private static String decodeLabel(byte[] utf8) throws ProtocolException {
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(utf8)).toString();
        } catch (CharacterCodingException e) {
            throw new ProtocolException(Reason.BAD_LABEL);
        }
    }

    public UUID eventId() {
        return eventId;
    }

    public long ticketCount() {
        return ticketCount;
    }

    public int maxTransfers() {
        return maxTransfers;
    }

    public PublicKey issuerKey() {
        return issuerKey;
    }

    public Collection<Device> devices() {
        return Collections.unmodifiableCollection(devices.values());
    }

    /** Null when the device is not enrolled. */
    public PublicKey keyOf(int device) {
        Device enrolled = devices.get(device);
        return enrolled == null ? null : enrolled.key();
    }

    /** Whether the manifest enrolls the device with exactly this key. */
    public boolean enrolls(int device, PublicKey key) {
        Device enrolled = devices.get(device);
        try {
            return enrolled != null && Arrays.equals(
                    EcdsaP256.encodePublicKey(enrolled.key()), EcdsaP256.encodePublicKey(key));
        } catch (ProtocolException e) {
            return false;
        }
    }

    public boolean isSpare(int device) {
        Device enrolled = devices.get(device);
        return enrolled != null && enrolled.role() == Device.Role.SPARE;
    }

    /** Whether the device could ever hold the group: as its first owner, or by receiving it. */
    public boolean mayHold(int device, long group) {
        return isSpare(device) || group(group).owner() == device;
    }

    public List<TicketGroup> groups() {
        return groups;
    }

    public boolean hasGroup(long index) {
        return index >= 0 && index < groups.size();
    }

    public TicketGroup group(long index) {
        if (!hasGroup(index)) {
            throw new IllegalArgumentException("no such group: " + index);
        }
        return groups.get((int) index);
    }

    public boolean hasTicket(long number) {
        return number >= 1 && number <= ticketCount;
    }

    public TicketGroup groupOfTicket(long number) {
        if (!hasTicket(number)) {
            throw new IllegalArgumentException("no such ticket: " + number);
        }
        return group(TicketGroup.indexOf(number));
    }

    public byte[] encoded() {
        return encoded.clone();
    }

    public byte[] digest() {
        return digest.clone();
    }
}
