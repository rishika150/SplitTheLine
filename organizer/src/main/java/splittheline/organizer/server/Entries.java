package splittheline.organizer.server;

import java.nio.ByteBuffer;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import splittheline.core.Bytes;
import splittheline.core.EventManifest;
import splittheline.core.EventStart;
import splittheline.core.Grant;
import splittheline.core.GrantChain;
import splittheline.core.JournalEntry;
import splittheline.core.ProtocolException;
import splittheline.core.Receipt;
import splittheline.core.TransferRequest;
import splittheline.core.UsedBitmap;
import splittheline.organizer.server.Views.EntryView;
import splittheline.organizer.server.Views.EvidenceView;

/** Journal entries as people can read them, with the signature in each checked again. */
@Component
class Entries {
    private final JdbcClient sql;

    Entries(JdbcClient sql) {
        this.sql = sql;
    }

    private record Stored(int device, JournalEntry entry, long submission) {}

    List<EntryView> of(UUID event, EventManifest manifest, int device, long after, int most) {
        return query("device = :device AND sequence > :sequence ORDER BY sequence, digest LIMIT "
                + most, event, device, after).stream()
                .map(stored -> describe(stored, manifest)).toList();
    }

    /** Only the entries that are named, which may be one of several with the same sequence. */
    List<EntryView> of(UUID event, EventManifest manifest, List<EvidenceView> evidence) {
        return evidence.stream().flatMap(ref -> query("device = :device AND sequence = :sequence"
                        + " ORDER BY digest", event, ref.device(), ref.sequence()).stream()
                        .filter(stored -> stored.entry().digest().toString().equals(ref.digest())))
                .map(stored -> describe(stored, manifest)).toList();
    }

    private List<Stored> query(String condition, UUID event, int device, long sequence) {
        return sql.sql("SELECT device, sequence, previous_digest, kind, operation_id, body, digest,"
                        + " submission_id FROM journal_entry WHERE event_id = :event AND " + condition)
                .param("event", event).param("device", device).param("sequence", sequence)
                .query((row, n) -> new Stored(row.getInt(1), new JournalEntry(row.getLong(2),
                        Bytes.of(row.getBytes(3)), JournalEntry.Kind.of(row.getInt(4)),
                        Bytes.of(row.getBytes(5)), Bytes.of(row.getBytes(6)), Bytes.of(row.getBytes(7))),
                        row.getLong(8)))
                .list();
    }

    private static EntryView describe(Stored stored, EventManifest manifest) {
        byte[] body = stored.entry().body().toByteArray();
        try {
            return switch (stored.entry().kind()) {
                case ENROLLED, CLOSED -> view(stored, null, null, null, null, null, null);
                case OPENED -> {
                    EventStart start = EventStart.decode(body);
                    yield view(stored, null, null, null, null, null,
                            isGenuine(() -> start.verify(manifest)));
                }
                case ADMITTED -> {
                    long ticket = Integer.toUnsignedLong(ByteBuffer.wrap(body).getInt());
                    yield view(stored, ticket, manifest.hasTicket(ticket)
                            ? manifest.groupOfTicket(ticket).label() : null, null, null, null, null);
                }
                case REQUESTED -> {
                    TransferRequest request = TransferRequest.decode(body);
                    yield view(stored, null, label(manifest, request.group()),
                            Events.nameOf(request.source()), Events.nameOf(request.recipient()), null,
                            isGenuine(() -> request.verify(manifest)));
                }
                case EXPORTED, IMPORTED, CONFLICT -> {
                    GrantChain chain = GrantChain.decode(body);
                    Grant grant = chain.last();
                    yield view(stored, null, label(manifest, grant.group()),
                            Events.nameOf(grant.source()), Events.nameOf(grant.destination()),
                            UsedBitmap.of(grant.bitmap()).count(),
                            isGenuine(() -> chain.verifyFor(manifest, grant.destination())));
                }
                case ACKNOWLEDGED -> {
                    Receipt receipt = Receipt.decode(body);
                    yield view(stored, null, label(manifest, receipt.group()), null,
                            Events.nameOf(receipt.recipient()), null,
                            isGenuine(() -> receipt.verify(manifest)));
                }
            };
        } catch (ProtocolException | RuntimeException e) {
            // It is evidence all the same, and it is shown as what it is.
            return view(stored, null, null, null, null, null, false);
        }
    }

    private static EntryView view(Stored stored, Long ticket, String lane, String from, String to,
            Integer used, Boolean verified) {
        JournalEntry entry = stored.entry();
        // The body of an admission is only its number, which is there already.
        String message = entry.body().size() > Integer.BYTES
                ? HexFormat.of().formatHex(entry.body().toByteArray()) : null;
        return new EntryView(Events.nameOf(stored.device()), stored.device(), entry.sequence(),
                entry.kind().name(), entry.digest().toString(), entry.previousDigest().toString(),
                ticket, lane, from, to, used, message, verified, stored.submission());
    }

    private static String label(EventManifest manifest, long group) {
        return manifest.hasGroup(group) ? manifest.group(group).label() : null;
    }

    private interface Check {
        void run() throws ProtocolException;
    }

    private static boolean isGenuine(Check check) {
        try {
            check.run();
            return true;
        } catch (ProtocolException e) {
            return false;
        }
    }
}
