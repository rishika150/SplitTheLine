package splittheline.organizer.server;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import splittheline.organizer.server.Events.Event;
import splittheline.organizer.server.Events.Phase;
import splittheline.organizer.server.Refusal.Code;
import splittheline.organizer.server.Views.IncidentView;
import splittheline.reconciliation.Incident;
import splittheline.reconciliation.Reconciliation;
import splittheline.reconciliation.Report;
import tools.jackson.databind.ObjectMapper;

/**
 * Compares the evidence whenever there is something new, and follows each incident from the time it was
 * noticed until it is cleared. People can add what they have found out. Nothing that they write changes
 * what the evidence says.
 */
@Component
class Investigation {
    enum State { OPEN, CLEARED }

    record Known(IncidentView incident, State state) {}

    private static final int LONGEST_NOTE = 2_000;

    private final JdbcClient sql;
    private final Events events;
    private final Intake intake;
    private final History history;
    private final Conclusions conclusions;
    private final ObjectMapper json;

    Investigation(JdbcClient sql, Events events, Intake intake, History history,
            Conclusions conclusions, ObjectMapper json) {
        this.sql = sql;
        this.events = events;
        this.intake = intake;
        this.history = history;
        this.conclusions = conclusions;
        this.json = json;
    }

    /** Always worked out from the evidence itself, and never from what was found before. */
    @Transactional
    Report examine(UUID id, long organizer) {
        Event event = events.lock(id, organizer);
        if (event.manifest() == null) {
            throw new Refusal(Code.WRONG_PHASE, event.phase().name(), "the event is not sealed");
        }
        Report report = Reconciliation.of(event.manifest(), intake.evidence(id));
        if (event.examinedRevision() != event.evidenceRevision()) {
            follow(event, report);
            sql.sql("UPDATE event SET examined_revision = evidence_revision WHERE id = :id")
                    .param("id", id).update();
        }
        return report;
    }

    /** While the doors are open it is only natural that evidence is missing, so that is not followed. */
    static boolean isFollowed(Incident incident, Phase phase) {
        return incident.kind().weight() == Incident.Weight.CONTRADICTION
                || phase == Phase.CLOSING || phase == Phase.CONCLUDED;
    }

    private void follow(Event event, Report report) {
        Map<String, Known> known = new HashMap<>();
        all(event.id()).forEach(one -> known.put(one.incident().key(), one));
        for (Incident incident : report.incidents()) {
            if (!isFollowed(incident, event.phase())) {
                continue;
            }
            IncidentView now = IncidentView.of(incident, event.manifest());
            Known before = known.remove(now.key());
            if (before == null) {
                sql.sql("INSERT INTO incident (event_id, key, kind, state, content)"
                                + " VALUES (:event, :key, :kind, 'OPEN', :content::jsonb)")
                        .param("event", event.id()).param("key", now.key())
                        .param("kind", now.kind()).param("content", json.writeValueAsString(now))
                        .update();
                note(event, now.key(), "FOUND");
            } else if (before.state() == State.CLEARED) {
                write(event.id(), now, State.OPEN);
                note(event, now.key(), "FOUND_AGAIN");
            } else if (!before.incident().equals(now)) {
                write(event.id(), now, State.OPEN);
                note(event, now.key(), "CHANGED");
            }
        }
        known.values().stream().filter(one -> one.state() == State.OPEN).forEach(gone -> {
            write(event.id(), gone.incident(), State.CLEARED);
            note(event, gone.incident().key(), "CLEARED");
        });
    }

    private void write(UUID event, IncidentView incident, State state) {
        sql.sql("UPDATE incident SET state = :state, content = :content::jsonb"
                        + " WHERE event_id = :event AND key = :key")
                .param("state", state.name()).param("content", json.writeValueAsString(incident))
                .param("event", event).param("key", incident.key()).update();
    }

    private void note(Event event, String incident, String what) {
        history.add(event.id(), incident, what, event.evidenceRevision(), null, null);
    }

    /** Everything that was ever found, also what has cleared up since. */
    List<Known> all(UUID event) {
        return sql.sql("SELECT content::text, state FROM incident WHERE event_id = :event ORDER BY key")
                .param("event", event)
                .query((row, n) -> new Known(json.readValue(row.getString(1), IncidentView.class),
                        State.valueOf(row.getString(2))))
                .list();
    }

    Known find(UUID event, String key) {
        Optional<Known> found = sql.sql("SELECT content::text, state FROM incident"
                        + " WHERE event_id = :event AND key = :key")
                .param("event", event).param("key", key)
                .query((row, n) -> new Known(json.readValue(row.getString(1), IncidentView.class),
                        State.valueOf(row.getString(2))))
                .optional();
        return found.orElseThrow(() -> new Refusal(Code.NOT_FOUND, "there is no such incident"));
    }

    /** What somebody has found out. It stays as it is, and it explains without excusing. */
    @Transactional
    void comment(UUID id, long organizer, String key, String text) {
        Event event = events.lock(id, organizer);
        find(id, key);
        if (text == null || text.isBlank() || text.length() > LONGEST_NOTE) {
            throw new Refusal(Code.INVALID_REQUEST, "NOTE",
                    "a note has 1 to " + LONGEST_NOTE + " characters");
        }
        history.add(id, key, "NOTE", event.evidenceRevision(), organizer, text.strip());
    }

    /**
     * Ends the event, and only if it adds up in full. Whatever anybody has written about an incident
     * makes no difference.
     */
    @Transactional
    void conclude(UUID id, long organizer) {
        Report report = examine(id, organizer);
        Event event = events.lock(id, organizer);
        Events.require(event, Phase.CLOSING);
        if (report.status() != Report.Status.RECONCILED) {
            throw new Refusal(Code.NOT_RECONCILED, report.status().name(),
                    "the evidence is not complete and free of contradictions");
        }
        events.phase(id, Phase.CONCLUDED);
        conclusions.add(event, organizer, report);
    }
}
