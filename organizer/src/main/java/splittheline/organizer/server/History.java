package splittheline.organizer.server;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** What happened to an event and its incidents, in the order in which this server noticed it. */
@Component
class History {
    /** @param at this server's clock. It says when something was noticed and not when it happened. */
    record Item(long id, String incident, OffsetDateTime at, String what, long evidenceRevision,
            String by, String note) {}

    private final JdbcClient sql;

    History(JdbcClient sql) {
        this.sql = sql;
    }

    void add(UUID event, String incident, String what, long revision, Long organizer, String note) {
        sql.sql("INSERT INTO history (event_id, incident_key, what, evidence_revision, organizer_id, note)"
                        + " VALUES (:event, :incident, :what, :revision, :organizer, :note)")
                .param("event", event).param("incident", incident).param("what", what)
                .param("revision", revision).param("organizer", organizer).param("note", note)
                .update();
    }

    List<Item> of(UUID event) {
        return query("h.event_id = :event", event, null);
    }

    List<Item> of(UUID event, String incident) {
        return query("h.event_id = :event AND h.incident_key = :incident", event, incident);
    }

    private List<Item> query(String condition, UUID event, String incident) {
        return sql.sql("SELECT h.id, h.incident_key, h.at, h.what, h.evidence_revision, o.name, h.note"
                        + " FROM history h LEFT JOIN organizer o ON o.id = h.organizer_id"
                        + " WHERE " + condition + " ORDER BY h.id")
                .param("event", event).param("incident", incident)
                .query((row, n) -> new Item(row.getLong(1), row.getString(2),
                        row.getObject(3, OffsetDateTime.class), row.getString(4), row.getLong(5),
                        row.getString(6), row.getString(7)))
                .list();
    }
}
