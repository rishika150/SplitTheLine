package splittheline.organizer.server;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import splittheline.organizer.server.Events.Event;
import splittheline.organizer.server.Events.Phase;
import splittheline.reconciliation.Report;

/**
 * What people have concluded, and whether it still holds. A conclusion is about the evidence of its time.
 * Later evidence never changes one without saying so: either the result is still the same, or the
 * conclusion is ended and stays visible together with what ended it.
 */
@Component
class Conclusions {
    /**
     * @param endedAt null as long as it holds
     * @param endedBy the phones whose evidence ended it
     * @param endedStatus what the evidence amounted to then
     */
    record Conclusion(OffsetDateTime at, String by, int admitted, OffsetDateTime endedAt,
            String endedBy, Report.Status endedStatus) {}

    private final JdbcClient sql;
    private final History history;

    Conclusions(JdbcClient sql, History history) {
        this.sql = sql;
        this.history = history;
    }

    void add(Event event, long organizer, Report report) {
        sql.sql("INSERT INTO conclusion (event_id, organizer_id, evidence_revision, admitted)"
                        + " VALUES (:event, :organizer, :revision, :admitted)")
                .param("event", event.id()).param("organizer", organizer)
                .param("revision", event.evidenceRevision())
                .param("admitted", report.totals().admitted()).update();
        history.add(event.id(), null, "CONCLUDED", event.evidenceRevision(), organizer, null);
    }

    Optional<Conclusion> latest(UUID event) {
        return sql.sql("SELECT c.at, o.name, c.admitted, c.ended_at, c.ended_by, c.ended_status"
                        + " FROM conclusion c JOIN organizer o ON o.id = c.organizer_id"
                        + " WHERE c.event_id = :event ORDER BY c.id DESC LIMIT 1")
                .param("event", event)
                .query((row, n) -> new Conclusion(row.getObject(1, OffsetDateTime.class),
                        row.getString(2), row.getInt(3), row.getObject(4, OffsetDateTime.class),
                        row.getString(5), row.getString(6) == null
                                ? null : Report.Status.valueOf(row.getString(6))))
                .optional();
    }

    /**
     * Called in the transaction that stores new evidence of a concluded event.
     *
     * @param report what all of the evidence amounts to now
     * @param phones whose evidence is new
     */
    void examineAgain(Event event, long revision, Report report, List<String> phones) {
        Conclusion conclusion = latest(event.id()).orElseThrow();
        String from = String.join(" ", phones);
        if (report.status() == Report.Status.RECONCILED
                && report.totals().admitted() == conclusion.admitted()) {
            history.add(event.id(), null, "CONFIRMED", revision, null, from);
            return;
        }
        sql.sql("UPDATE conclusion SET ended_at = now(), ended_by = :phones, ended_status = :status"
                        + " WHERE event_id = :event AND ended_at IS NULL")
                .param("phones", from).param("status", report.status().name())
                .param("event", event.id()).update();
        sql.sql("UPDATE event SET phase = :phase WHERE id = :event")
                .param("phase", Phase.CLOSING.name()).param("event", event.id()).update();
        history.add(event.id(), null, "REOPENED", revision, null, from);
    }
}
