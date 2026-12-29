package splittheline.organizer.server;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import splittheline.core.EventManifest;
import splittheline.core.JournalEntry;
import splittheline.core.TicketGroup;
import splittheline.reconciliation.EvidenceRef;
import splittheline.reconciliation.Incident;
import splittheline.reconciliation.Report;

/**
 * What the organizer's page is given. Phones have letters and lanes have labels here, as on their screens
 * and signs. Everything in it was counted from stored records.
 */
final class Views {
    private Views() {}

    /** @param reopened it had been concluded, and that does not hold any more */
    record EventSummary(UUID id, String name, Events.Phase phase, boolean reopened, int tickets,
            int phones, OffsetDateTime createdAt) {}

    /**
     * @param report null until the event is sealed
     * @param conclusion the latest one, also if it does not hold any more. Null if there was none.
     */
    record EventView(
            UUID id, String name, Events.Phase phase, int tickets, int maxTransfers,
            OffsetDateTime createdAt, String fingerprint, boolean fitsOneCode, List<PhoneView> phones,
            List<LaneView> lanes, ReportView report, RefusedCounts refused,
            Conclusions.Conclusion conclusion) {}

    /**
     * @param registered whether its key is known
     * @param joined it has shown a journal, signed with its key. That is the first proof that it has it.
     * @param opened it has scanned the opening code
     * @param closed it has signed the end of its journal
     * @param heardAt when it last handed something in, by this server's clock
     */
    record PhoneView(
            int device, String name, String role, boolean registered, String fingerprint,
            boolean joined, boolean opened, boolean closed, OffsetDateTime heardAt, String journal,
            long unbrokenTo, List<Report.Range> missing, int admissions, List<String> waitingFor) {}

    /** @param state null until the event is sealed */
    record LaneView(
            int position, String label, long firstTicket, long lastTicket, String owner, String state,
            String holder, int admitted, Integer usedAtHandover, List<TransferView> transfers) {}

    record TransferView(String from, String to, int used, boolean released, boolean received,
            boolean confirmed) {}

    record ReportView(
            Report.Status status, long evidenceRevision, Report.Totals totals, int completeJournals,
            int finishedLanes, List<IncidentView> incidents) {}

    record RefusedCounts(int total, List<ReasonCount> reasons) {}

    record ReasonCount(String reason, int count) {}

    /**
     * @param facts as numbers, see {@link Incident.Kind}
     * @param phones letters of the phones that are named in the facts, if it is about phones
     */
    record IncidentView(
            String key, String kind, String weight, String phone, String lane, Long ticket,
            List<Long> facts, List<String> phones, List<EvidenceView> evidence) {

        static IncidentView of(Incident incident, EventManifest manifest) {
            return new IncidentView(incident.key(), incident.kind().name(),
                    incident.kind().weight().name(),
                    incident.device().isPresent()
                            ? Events.nameOf(incident.device().getAsInt()) : null,
                    incident.lane().isPresent()
                            ? manifest.group(incident.lane().getAsLong()).label() : null,
                    incident.ticket().isPresent() ? incident.ticket().getAsLong() : null,
                    incident.facts(), named(incident),
                    incident.evidence().stream().map(EvidenceView::of).toList());
        }

        private static List<String> named(Incident incident) {
            return switch (incident.kind()) {
                case CONFLICTING_GRANTS, HANDOVER_NOT_RECORDED, RECEIPT_WITHOUT_IMPORT,
                        HANDOVER_NOT_RECEIVED -> incident.facts().stream()
                        .map(device -> Events.nameOf((int) (long) device)).toList();
                case OPEN_REQUEST -> List.of(Events.nameOf((int) (long) incident.facts().get(0)));
                default -> List.of();
            };
        }
    }

    record EvidenceView(String phone, int device, long sequence, String kind, String digest) {
        static EvidenceView of(EvidenceRef ref) {
            return new EvidenceView(Events.nameOf(ref.device()), ref.device(), ref.sequence(),
                    ref.kind().name(), ref.digest().toString());
        }
    }

    record IncidentDetail(IncidentView incident, Investigation.State state,
            List<EntryView> evidence, List<History.Item> history) {}

    /**
     * One journal entry in readable fields. What does not belong to its kind is null.
     *
     * @param verified whether the signed message in it is genuine. Null if it has none.
     * @param used tickets that a handover says were used
     * @param submission the upload that brought it
     */
    record EntryView(
            String phone, int device, long sequence, String kind, String digest, String previousDigest,
            Long ticket, String lane, String from, String to, Integer used, String message,
            Boolean verified, long submission) {}

    static LaneView lane(TicketGroup group, Report.Lane lane) {
        return new LaneView((int) group.index(), group.label(), group.firstTicket(),
                group.lastTicket(), Events.nameOf(group.owner()), lane.state().name(),
                Events.nameOf(lane.holder()), lane.admitted(),
                lane.usedAtHandover().isPresent() ? lane.usedAtHandover().getAsInt() : null,
                lane.transfers().stream().map(transfer -> new TransferView(
                        Events.nameOf(transfer.from()), Events.nameOf(transfer.to()), transfer.used(),
                        transfer.released(), transfer.received(), transfer.confirmed())).toList());
    }

    static boolean has(List<JournalEntry> entries, JournalEntry.Kind kind) {
        return entries.stream().anyMatch(entry -> entry.kind() == kind);
    }
}
