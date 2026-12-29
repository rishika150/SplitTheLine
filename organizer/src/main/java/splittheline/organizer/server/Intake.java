package splittheline.organizer.server;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import splittheline.core.Bytes;
import splittheline.core.FinalHead;
import splittheline.core.JournalEntry;
import splittheline.core.ProtocolException;
import splittheline.evidence.EvidenceBatch;
import splittheline.evidence.EvidenceException;
import splittheline.evidence.RefusedScan;
import splittheline.organizer.server.Events.Event;
import splittheline.organizer.server.Events.Phase;
import splittheline.organizer.server.Refusal.Code;
import splittheline.organizer.server.Views.ReasonCount;
import splittheline.reconciliation.DeviceEvidence;
import splittheline.reconciliation.Reconciliation;

/**
 * Takes evidence in and keeps all of it. What does not verify is turned away and leaves a trace. What
 * verifies and contradicts something else is kept beside it. Handing the same in twice changes nothing.
 */
@Component
class Intake {
    enum Channel {
        /** A file that a phone has saved. */
        FILE,
        /** A code that a phone has shown. */
        PICTURE,
        /** A phone's own request. */
        PHONE
    }

    enum Outcome { ACCEPTED, REPEATED, CONFLICTING, REJECTED }

    /**
     * @param device null if the batch cannot be believed
     * @param reason why it was turned away, or null
     */
    record Result(Outcome outcome, Integer device, String reason, int newEntries, int repeatedEntries,
            int newRefusals) {}

    record Submission(long id, OffsetDateTime receivedAt, String channel, Outcome outcome,
            Integer device, String reason, int newEntries, int repeatedEntries, int newRefusals) {}

    record Refused(int device, long number, long afterSequence, String reason, Long ticket) {}

    /** An honest phone has one entry for each place, so this is far beyond anything that is real. */
    private static final int MOST_VERSIONS = 8;

    private final JdbcClient sql;
    private final JdbcTemplate batches;
    private final Events events;
    private final Conclusions conclusions;

    Intake(JdbcClient sql, JdbcTemplate batches, Events events, Conclusions conclusions) {
        this.sql = sql;
        this.batches = batches;
        this.events = events;
        this.conclusions = conclusions;
    }

    /** All of them are looked at, even if one of them is turned away. */
    @Transactional
    List<Result> take(UUID eventId, Channel channel, List<byte[]> received) {
        sql.sql("SELECT 1 FROM event WHERE id = :id FOR UPDATE").param("id", eventId)
                .query(Integer.class).optional();
        Event event = events.findSealed(eventId).orElseThrow(
                () -> new Refusal(Code.WRONG_PHASE, Phase.DRAFT.name(), "the event is not sealed"));
        List<Result> results = new ArrayList<>();
        for (byte[] batch : received) {
            results.add(take(event, channel, batch));
        }
        boolean isNew = results.stream().anyMatch(result -> result.newEntries() > 0
                || result.newRefusals() > 0 || result.outcome() == Outcome.ACCEPTED
                || result.outcome() == Outcome.CONFLICTING);
        if (isNew) {
            sql.sql("UPDATE event SET evidence_revision = evidence_revision + 1 WHERE id = :id")
                    .param("id", eventId).update();
            if (event.phase() == Phase.CONCLUDED) {
                conclusions.examineAgain(event, event.evidenceRevision() + 1,
                        Reconciliation.of(event.manifest(), evidence(eventId)),
                        results.stream().filter(result -> result.outcome() == Outcome.ACCEPTED
                                        || result.outcome() == Outcome.CONFLICTING)
                                .map(result -> Events.nameOf(result.device())).distinct().toList());
            }
        }
        return results;
    }

    private Result take(Event event, Channel channel, byte[] encoded) {
        EvidenceBatch batch;
        try {
            batch = EvidenceBatch.open(encoded, event.manifest());
        } catch (EvidenceException e) {
            record(event.id(), channel, encoded,
                    new Result(Outcome.REJECTED, null, e.problem().name(), 0, 0, 0));
            return new Result(Outcome.REJECTED, null, e.problem().name(), 0, 0, 0);
        }
        int device = batch.device();
        Map<Long, Set<Bytes>> known = known(event.id(), batch);
        List<JournalEntry> fresh = new ArrayList<>();
        boolean conflicting = false;
        for (JournalEntry entry : batch.entries()) {
            Set<Bytes> here = known.computeIfAbsent(entry.sequence(), sequence -> new HashSet<>());
            conflicting |= !here.isEmpty() && !here.contains(entry.digest());
            if (here.size() >= MOST_VERSIONS && !here.contains(entry.digest())) {
                Result result = new Result(Outcome.REJECTED, device, "TOO_MANY_VERSIONS", 0, 0, 0);
                record(event.id(), channel, encoded, result);
                return result;
            }
            if (here.add(entry.digest())) {
                fresh.add(entry);
            }
        }
        List<RefusedScan> refusals = newRefusals(event.id(), batch);
        Optional<FinalHead> head = batch.finalHead().filter(end -> !has(event.id(), end));
        conflicting |= head.isPresent() && hasAnyEnd(event.id(), device);

        boolean isNew = !fresh.isEmpty() || !refusals.isEmpty() || head.isPresent();
        Result result = new Result(
                conflicting ? Outcome.CONFLICTING : isNew ? Outcome.ACCEPTED : Outcome.REPEATED,
                device, null, fresh.size(), batch.entries().size() - fresh.size(), refusals.size());
        long submission = record(event.id(), channel, encoded, result);
        store(event.id(), device, submission, fresh, refusals, head);
        if (isNew) {
            // An old file that is added once more is no news of the phone.
            sql.sql("UPDATE phone SET heard_at = now() WHERE event_id = :event AND device = :device")
                    .param("event", event.id()).param("device", device).update();
        }
        return result;
    }

    private Map<Long, Set<Bytes>> known(UUID event, EvidenceBatch batch) {
        Map<Long, Set<Bytes>> known = new HashMap<>();
        if (!batch.entries().isEmpty()) {
            long first = batch.entries().get(0).sequence();
            sql.sql("SELECT sequence, digest FROM journal_entry WHERE event_id = :event"
                            + " AND device = :device AND sequence BETWEEN :first AND :last")
                    .param("event", event).param("device", batch.device()).param("first", first)
                    .param("last", first + batch.entries().size() - 1)
                    .query(row -> {
                        known.computeIfAbsent(row.getLong(1), sequence -> new HashSet<>())
                                .add(Bytes.of(row.getBytes(2)));
                    });
        }
        return known;
    }

    private List<RefusedScan> newRefusals(UUID event, EvidenceBatch batch) {
        if (batch.refusals().isEmpty()) {
            return List.of();
        }
        Set<RefusedScan> known = new HashSet<>(sql.sql("SELECT number, after_sequence, reason, ticket"
                        + " FROM refused_scan"
                        + " WHERE event_id = :event AND device = :device AND number IN (:numbers)")
                .param("event", event).param("device", batch.device())
                .param("numbers", batch.refusals().stream().map(RefusedScan::number).toList())
                .query((row, n) -> new RefusedScan(row.getLong(1), row.getLong(2),
                        RefusedScan.Reason.valueOf(row.getString(3)),
                        Optional.ofNullable(row.getObject(4, Long.class)))).list());
        return batch.refusals().stream().filter(known::add).toList();
    }

    private boolean has(UUID event, FinalHead head) {
        return sql.sql("SELECT EXISTS (SELECT 1 FROM final_head WHERE event_id = :event"
                        + " AND device = :device AND sequence = :sequence AND digest = :digest)")
                .param("event", event).param("device", head.device())
                .param("sequence", head.sequence()).param("digest", head.digest().toByteArray())
                .query(Boolean.class).single();
    }

    private boolean hasAnyEnd(UUID event, int device) {
        return sql.sql("SELECT EXISTS (SELECT 1 FROM final_head WHERE event_id = :event"
                        + " AND device = :device)")
                .param("event", event).param("device", device).query(Boolean.class).single();
    }

    private void store(UUID event, int device, long submission, List<JournalEntry> entries,
            List<RefusedScan> refusals, Optional<FinalHead> head) {
        batches.batchUpdate("INSERT INTO journal_entry (event_id, device, sequence, digest,"
                        + " previous_digest, kind, operation_id, body, submission_id)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                entries.stream().map(entry -> new Object[] {event, device, entry.sequence(),
                        entry.digest().toByteArray(), entry.previousDigest().toByteArray(),
                        entry.kind().code(), entry.operationId().toByteArray(),
                        entry.body().toByteArray(), submission}).toList());
        batches.batchUpdate("INSERT INTO refused_scan (event_id, device, number, after_sequence,"
                        + " reason, ticket, submission_id) VALUES (?, ?, ?, ?, ?, ?, ?)",
                refusals.stream().map(refusal -> new Object[] {event, device, refusal.number(),
                        refusal.afterSequence(), refusal.reason().name(),
                        refusal.ticket().orElse(null), submission}).toList());
        head.ifPresent(end -> sql.sql("INSERT INTO final_head (event_id, device, sequence, digest,"
                        + " envelope, submission_id)"
                        + " VALUES (:event, :device, :sequence, :digest, :envelope, :submission)")
                .param("event", event).param("device", device).param("sequence", end.sequence())
                .param("digest", end.digest().toByteArray()).param("envelope", end.encoded())
                .param("submission", submission).update());
    }

    private long record(UUID event, Channel channel, byte[] encoded, Result result) {
        return sql.sql("INSERT INTO submission (event_id, channel, outcome, device, reason, digest,"
                        + " new_entries, repeated_entries, new_refusals) VALUES (:event, :channel,"
                        + " :outcome, :device, :reason, :digest, :fresh, :repeated, :refusals)"
                        + " RETURNING id")
                .param("event", event).param("channel", channel.name())
                .param("outcome", result.outcome().name()).param("device", result.device())
                .param("reason", result.reason()).param("digest", sha256(encoded))
                .param("fresh", result.newEntries()).param("repeated", result.repeatedEntries())
                .param("refusals", result.newRefusals()).query(Long.class).single();
    }

    // Reading it back

    Map<Integer, DeviceEvidence> evidence(UUID event) {
        return evidence(event, "");
    }

    DeviceEvidence evidence(UUID event, int device) {
        return evidence(event, " AND device = " + device).getOrDefault(device, DeviceEvidence.NONE);
    }

    private Map<Integer, DeviceEvidence> evidence(UUID event, String condition) {
        Map<Integer, List<JournalEntry>> entries = new HashMap<>();
        sql.sql("SELECT device, sequence, previous_digest, kind, operation_id, body, digest"
                        + " FROM journal_entry WHERE event_id = :event" + condition).param("event", event)
                .query(row -> {
                    entries.computeIfAbsent(row.getInt(1), device -> new ArrayList<>())
                            .add(new JournalEntry(row.getLong(2), Bytes.of(row.getBytes(3)),
                                    JournalEntry.Kind.of(row.getInt(4)), Bytes.of(row.getBytes(5)),
                                    Bytes.of(row.getBytes(6)), Bytes.of(row.getBytes(7))));
                });
        Map<Integer, List<FinalHead>> heads = new HashMap<>();
        for (byte[] envelope : sql.sql("SELECT envelope FROM final_head WHERE event_id = :event"
                + condition).param("event", event).query(byte[].class).list()) {
            try {
                FinalHead head = FinalHead.decode(envelope);
                heads.computeIfAbsent(head.device(), device -> new ArrayList<>()).add(head);
            } catch (ProtocolException e) {
                throw new IllegalStateException("a stored final head is damaged", e);
            }
        }
        Map<Integer, DeviceEvidence> evidence = new HashMap<>();
        Set<Integer> devices = new HashSet<>(entries.keySet());
        devices.addAll(heads.keySet());
        devices.forEach(device -> evidence.put(device, new DeviceEvidence(
                entries.getOrDefault(device, List.of()), heads.getOrDefault(device, List.of()))));
        return evidence;
    }

    List<ReasonCount> refusedByReason(UUID event) {
        return sql.sql("SELECT reason, count(*) FROM refused_scan WHERE event_id = :event"
                        + " GROUP BY reason ORDER BY count(*) DESC, reason").param("event", event)
                .query((row, n) -> new ReasonCount(row.getString(1), row.getInt(2))).list();
    }

    List<Submission> submissions(UUID event) {
        return sql.sql("SELECT * FROM submission WHERE event_id = :event ORDER BY id DESC LIMIT 500")
                .param("event", event)
                .query((row, n) -> new Submission(row.getLong("id"),
                        row.getObject("received_at", OffsetDateTime.class), row.getString("channel"),
                        Outcome.valueOf(row.getString("outcome")),
                        row.getObject("device", Integer.class), row.getString("reason"),
                        row.getInt("new_entries"), row.getInt("repeated_entries"),
                        row.getInt("new_refusals")))
                .list();
    }

    /** By phone, and by the only order that a phone has. */
    List<Refused> refusals(UUID event, int most) {
        return sql.sql("SELECT device, number, after_sequence, reason, ticket FROM refused_scan"
                        + " WHERE event_id = :event ORDER BY device, number, submission_id LIMIT :most")
                .param("event", event).param("most", most)
                .query((row, n) -> new Refused(row.getInt(1), row.getLong(2), row.getLong(3),
                        row.getString(4), row.getObject(5, Long.class)))
                .list();
    }

    private static byte[] sha256(byte[] content) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(content);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
