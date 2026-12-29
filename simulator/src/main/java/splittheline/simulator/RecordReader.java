package splittheline.simulator;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import splittheline.core.Bytes;
import splittheline.core.EventManifest;
import splittheline.core.Grant;
import splittheline.core.GrantChain;
import splittheline.core.JournalEntry;
import splittheline.core.ProtocolException;
import splittheline.core.Receipt;
import splittheline.core.SignedGrant;
import splittheline.core.Ticket;
import splittheline.core.TicketGroup;
import splittheline.core.TransferRequest;
import splittheline.core.UsedBitmap;
import splittheline.simulator.view.RecordsView;
import splittheline.simulator.view.RecordsView.Field;
import splittheline.simulator.view.RecordsView.Part;
import splittheline.simulator.view.RecordsView.SignedRecordView;

/**
 * Puts signed records into words, and has the protocol's own classes check them again. What a scanner
 * has comes from its journal and its screen, and what the server has from its inbox, so nothing has to be
 * left out for them.
 */
final class RecordReader {
    private final Simulation simulation;
    private final StepRecord record;
    private final EventManifest manifest;

    RecordReader(Simulation simulation, StepRecord record) {
        this.simulation = simulation;
        this.record = record;
        this.manifest = simulation.manifest();
    }

    RecordsView observer() {
        List<SignedRecordView> records = new ArrayList<>();
        for (Message message : record.messages()) {
            records.add(read(message.type().name(), message.bytes(), message.id(), null, null));
        }
        for (Forgery.Shown shown : record.forged()) {
            records.add(read(shown.forgery().kind().name(), shown.bytes(), null, null,
                    shown.forgery().name()));
        }
        return new RecordsView(Projection.OBSERVER, records);
    }

    RecordsView scanner(int id) {
        Map<Bytes, SignedRecordView> records = new LinkedHashMap<>();
        for (JournalEntry entry : simulation.journal(
                id, record.scanners().get(id).snapshot().journalLength())) {
            fromJournal(entry, records);
        }
        if (record.scanners().get(id).power() == VirtualScanner.Power.RUNNING) {
            record.scanners().get(id).snapshot().groups().stream()
                    .flatMap(view -> view.messages().stream())
                    .forEach(message -> records.computeIfAbsent(message.envelope(), bytes ->
                            read(message.type().name(), bytes, null, null, null)));
        }
        return new RecordsView(SyntheticEvent.nameOf(id), List.copyOf(records.values()));
    }

    RecordsView server() {
        List<SignedRecordView> all = new ArrayList<>();
        manifest.devices().forEach(device -> {
            Map<Bytes, SignedRecordView> records = new LinkedHashMap<>();
            record.inbox().from(device.id()).entries().forEach(entry -> fromJournal(entry, records));
            all.addAll(records.values());
        });
        return new RecordsView(TraceEvent.SERVER, all);
    }

    private void fromJournal(JournalEntry entry, Map<Bytes, SignedRecordView> records) {
        String type = switch (entry.kind()) {
            case REQUESTED -> "REQUEST";
            case EXPORTED, IMPORTED, CONFLICT -> "GRANT";
            case ACKNOWLEDGED -> "RECEIPT";
            case ENROLLED, OPENED, ADMITTED, CLOSED -> null;
        };
        if (type != null) {
            records.computeIfAbsent(entry.body(),
                    bytes -> read(type, bytes, null, entry.sequence(), null));
        }
    }

    private SignedRecordView read(
            String type, Bytes bytes, String message, Long entry, String forgery) {
        List<Part> parts = new ArrayList<>();
        String problem = null;
        try {
            byte[] envelope = bytes.toByteArray();
            switch (type) {
                case "TICKET" -> {
                    Ticket ticket = Ticket.decode(envelope);
                    parts.add(new Part(digest(envelope, Ticket.SIZE), "Organizer", List.of(
                            event(ticket.manifestDigest()),
                            new Field("ticket", Long.toString(ticket.number())))));
                    ticket.verify(manifest);
                }
                case "REQUEST" -> {
                    TransferRequest request = TransferRequest.decode(envelope);
                    parts.add(new Part(digest(envelope, TransferRequest.SIZE),
                            name(request.recipient()), List.of(event(request.manifestDigest()),
                                    group(request.group()),
                                    new Field("from", name(request.source())),
                                    new Field("to", name(request.recipient())),
                                    new Field("nonce", hex(request.nonce())))));
                    request.verify(manifest);
                }
                case "GRANT" -> {
                    GrantChain chain = GrantChain.decode(envelope);
                    chain.hops().forEach(hop -> parts.add(part(hop)));
                    chain.verifyFor(manifest, chain.last().destination());
                }
                case "RECEIPT" -> {
                    Receipt receipt = Receipt.decode(envelope);
                    parts.add(new Part(digest(envelope, Receipt.SIZE), name(receipt.recipient()),
                            List.of(event(receipt.manifestDigest()), group(receipt.group()),
                                    new Field("to", name(receipt.recipient())),
                                    new Field("grant", hex(receipt.grantId())))));
                    receipt.verify(manifest);
                }
                default -> throw new IllegalArgumentException(type);
            }
        } catch (ProtocolException e) {
            problem = e.reason().name();
        }
        return new SignedRecordView(type, message, entry, forgery, bytes.size(), parts,
                problem == null, problem);
    }

    private Part part(SignedGrant hop) {
        Grant grant = hop.grant();
        return new Part(hex(grant.id()), name(grant.source()), List.of(
                event(grant.manifestDigest()), group(grant.group()),
                new Field("transfer", Integer.toString(grant.hop())),
                new Field("from", name(grant.source())),
                new Field("to", name(grant.destination())), new Field("nonce", hex(grant.nonce())),
                new Field("parent", hex(grant.parentId())),
                new Field("usedTickets", used(grant))));
    }

    private String used(Grant grant) {
        if (!manifest.hasGroup(grant.group())) {
            return "";
        }
        TicketGroup group = manifest.group(grant.group());
        try {
            UsedBitmap used = UsedBitmap.of(grant.bitmap());
            List<Long> tickets = new ArrayList<>();
            for (int position = 0; position < group.size(); position++) {
                if (used.isUsed(position)) {
                    tickets.add(group.firstTicket() + position);
                }
            }
            return tickets.stream().map(String::valueOf).collect(Collectors.joining(", "));
        } catch (ProtocolException e) {
            return "";
        }
    }

    private Field event(byte[] digest) {
        return new Field(
                Arrays.equals(digest, manifest.digest()) ? "thisEvent" : "otherEvent", hex(digest));
    }

    private Field group(long index) {
        return new Field("group", manifest.hasGroup(index)
                ? manifest.group(index).label() : "unknown group " + index);
    }

    private String name(int device) {
        return manifest.keyOf(device) == null
                ? "unknown device " + device : SyntheticEvent.nameOf(device);
    }

    private static String digest(byte[] envelope, int size) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sha.update(envelope, 0, size);
            return hex(sha.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] bytes) {
        return HexFormat.of().formatHex(bytes);
    }
}
