package splittheline.organizer.server;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import splittheline.core.EventManifest;
import splittheline.core.Fingerprint;
import splittheline.core.JournalEntry;
import splittheline.core.ProtocolException;
import splittheline.core.TicketGroup;
import splittheline.evidence.EvidenceException;
import splittheline.evidence.EvidenceFile;
import splittheline.organizer.server.Events.Event;
import splittheline.organizer.server.Events.Phone;
import splittheline.organizer.server.Events.Plan;
import splittheline.organizer.server.Intake.Channel;
import splittheline.organizer.server.Organizers.Organizer;
import splittheline.organizer.server.Refusal.Code;
import splittheline.organizer.server.Views.EntryView;
import splittheline.organizer.server.Views.EventSummary;
import splittheline.organizer.server.Views.EventView;
import splittheline.organizer.server.Views.IncidentDetail;
import splittheline.organizer.server.Views.IncidentView;
import splittheline.organizer.server.Views.LaneView;
import splittheline.organizer.server.Views.PhoneView;
import splittheline.organizer.server.Views.ReasonCount;
import splittheline.organizer.server.Views.RefusedCounts;
import splittheline.organizer.server.Views.ReportView;
import splittheline.qr.QrSymbol;
import splittheline.reconciliation.DeviceEvidence;
import splittheline.reconciliation.Report;
import tools.jackson.databind.ObjectMapper;

/** Everything that a signed-in person can do. Each method asks whose event it is. */
@RestController
class EventController {
    private static final int MOST_ENTRIES = 200;
    private static final int MOST_REFUSALS = 2_000;

    private final Organizers organizers;
    private final Attempts attempts;
    private final Events events;
    private final Intake intake;
    private final Investigation investigation;
    private final History history;
    private final Conclusions conclusions;
    private final Entries entries;
    private final Challenges challenges;
    private final OrganizerSettings settings;
    private final ObjectMapper json;

    EventController(Organizers organizers, Attempts attempts, Events events, Intake intake,
            Investigation investigation, History history, Conclusions conclusions, Entries entries,
            Challenges challenges, OrganizerSettings settings, ObjectMapper json) {
        this.organizers = organizers;
        this.attempts = attempts;
        this.events = events;
        this.intake = intake;
        this.investigation = investigation;
        this.history = history;
        this.conclusions = conclusions;
        this.entries = entries;
        this.challenges = challenges;
        this.settings = settings;
        this.json = json;
    }

    // Who

    /** @param name null if nobody is signed in */
    record Session(String name, boolean setUp) {}

    record Setup(String code, String name, String password) {}

    @GetMapping(Access.SESSION)
    Session session(@AuthenticationPrincipal Organizer who) {
        return new Session(who == null ? null : who.name(), organizers.isSetUp());
    }

    @PostMapping("/v1/setup")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setUp(@RequestBody Setup setup) throws IOException {
        attempts.require("setup");
        try {
            organizers.setUp(setup.code(), setup.name(), setup.password());
        } catch (Refusal refusal) {
            if (refusal.code() == Code.WRONG_CREDENTIALS) {
                attempts.failed("setup");
            }
            throw refusal;
        }
    }

    // Events

    record Created(UUID id) {}

    record Without(List<Integer> without) {}

    record Pairing(String code, OffsetDateTime until) {}

    @GetMapping("/v1/events")
    List<EventSummary> list(@AuthenticationPrincipal Organizer who) {
        return events.of(who.id()).stream().map(event -> new EventSummary(event.id(), event.name(),
                event.phase(), conclusions.latest(event.id())
                        .filter(conclusion -> conclusion.endedAt() != null).isPresent(),
                event.tickets(), events.phones(event.id()).size(), event.createdAt()))
                .toList();
    }

    @PostMapping("/v1/events")
    @ResponseStatus(HttpStatus.CREATED)
    Created create(@AuthenticationPrincipal Organizer who, @RequestBody Plan plan) {
        return new Created(events.create(who.id(), plan));
    }

    @PutMapping("/v1/events/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void change(@AuthenticationPrincipal Organizer who, @PathVariable UUID id,
            @RequestBody Plan plan) {
        events.change(id, who.id(), plan);
    }

    @DeleteMapping("/v1/events/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void discard(@AuthenticationPrincipal Organizer who, @PathVariable UUID id) {
        events.discard(id, who.id());
    }

    @GetMapping("/v1/events/{id}")
    EventView show(@AuthenticationPrincipal Organizer who, @PathVariable UUID id)
            throws ProtocolException {
        Event event = events.find(id, who.id());
        return event.manifest() == null ? draft(event) : sealed(id, who.id());
    }

    private EventView draft(Event event) throws ProtocolException {
        List<PhoneView> phones = new ArrayList<>();
        for (Phone phone : events.phones(event.id())) {
            phones.add(phone(phone, List.of(), null));
        }
        List<LaneView> lanes = events.lanes(event.id()).stream().map(lane -> {
            TicketGroup group = TicketGroup.of(
                    lane.position(), lane.label(), lane.owner(), event.tickets());
            return new LaneView(lane.position(), lane.label(), group.firstTicket(),
                    group.lastTicket(), Events.nameOf(lane.owner()), null, null, 0, null, List.of());
        }).toList();
        return new EventView(event.id(), event.name(), event.phase(), event.tickets(),
                event.maxTransfers(), event.createdAt(), null, false, phones, lanes, null, null,
                null);
    }

    private EventView sealed(UUID id, long organizer) throws ProtocolException {
        Report report = investigation.examine(id, organizer);
        // Read again, because the examination may have come after another upload.
        Event event = events.find(id, organizer);
        EventManifest manifest = event.manifest();
        Map<Integer, DeviceEvidence> evidence = intake.evidence(id);
        List<PhoneView> phones = new ArrayList<>();
        for (Phone phone : events.phones(id)) {
            Report.Device device = report.devices().stream()
                    .filter(one -> one.id() == phone.device()).findFirst().orElseThrow();
            phones.add(phone(phone,
                    evidence.getOrDefault(phone.device(), DeviceEvidence.NONE).entries(),
                    new Reported(device, manifest)));
        }
        List<LaneView> lanes = report.lanes().stream()
                .map(lane -> Views.lane(manifest.group(lane.index()), lane)).toList();
        ReportView reported = new ReportView(report.status(), event.evidenceRevision(),
                report.totals(),
                (int) report.devices().stream()
                        .filter(device -> device.journal() == Report.Journal.COMPLETE).count(),
                (int) report.lanes().stream()
                        .filter(lane -> lane.state() == Report.LaneState.FINISHED).count(),
                report.incidents().stream()
                        .filter(incident -> Investigation.isFollowed(incident, event.phase()))
                        .map(incident -> IncidentView.of(incident, manifest)).toList());
        return new EventView(id, event.name(), event.phase(), event.tickets(), event.maxTransfers(),
                event.createdAt(), Fingerprint.of(manifest), fitsOneCode(id), phones, lanes, reported,
                refused(id), conclusions.latest(id).orElse(null));
    }

    private record Reported(Report.Device device, EventManifest manifest) {}

    private static PhoneView phone(Phone phone, List<JournalEntry> journal, Reported reported)
            throws ProtocolException {
        Report.Device device = reported == null ? null : reported.device();
        return new PhoneView(phone.device(), Events.nameOf(phone.device()), phone.role().name(),
                phone.key() != null, phone.key() == null ? null : Fingerprint.of(phone.key()),
                Views.has(journal, JournalEntry.Kind.ENROLLED),
                Views.has(journal, JournalEntry.Kind.OPENED),
                device != null && device.signedEnd().isPresent(), phone.heardAt(),
                device == null ? null : device.journal().name(),
                device == null ? 0 : device.unbrokenTo(),
                device == null ? List.of() : device.missing(),
                device == null ? 0 : device.admissions(),
                device == null ? List.of() : device.waitingFor().stream()
                        .map(lane -> reported.manifest().group(lane).label()).toList());
    }

    private RefusedCounts refused(UUID id) {
        List<ReasonCount> reasons = intake.refusedByReason(id);
        return new RefusedCounts(reasons.stream().mapToInt(ReasonCount::count).sum(), reasons);
    }

    // Phones, before the event is sealed

    /** Takes a picture of the code that a new phone shows, or the bytes of that code. */
    @PostMapping("/v1/events/{id}/phones/{device}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void register(@AuthenticationPrincipal Organizer who, @PathVariable UUID id,
            @PathVariable int device, HttpServletRequest request) throws IOException {
        events.register(id, who.id(), device, content(request));
    }

    @DeleteMapping("/v1/events/{id}/phones/{device}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void unregister(@AuthenticationPrincipal Organizer who, @PathVariable UUID id,
            @PathVariable int device) {
        events.unregister(id, who.id(), device);
    }

    /** A code with which one phone can register itself for this place, once and soon. */
    @PostMapping("/v1/events/{id}/phones/{device}/pairing")
    Pairing pair(@AuthenticationPrincipal Organizer who, @PathVariable UUID id,
            @PathVariable int device) {
        Events.require(events.find(id, who.id()), Events.Phase.DRAFT);
        if (events.phones(id).stream().noneMatch(phone -> phone.device() == device)) {
            throw new Refusal(Code.NOT_FOUND, "there is no such place");
        }
        byte[] challenge = challenges.give(
                new Challenges.Use("pairing", id.toString(), device), settings.pairingLifetime());
        return new Pairing(Base64.getUrlEncoder().withoutPadding().encodeToString(challenge),
                OffsetDateTime.now().plus(settings.pairingLifetime()));
    }

    // From one phase to the next

    @PostMapping("/v1/events/{id}/seal")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void seal(@AuthenticationPrincipal Organizer who, @PathVariable UUID id) {
        events.seal(id, who.id());
    }

    @PostMapping("/v1/events/{id}/open")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void open(@AuthenticationPrincipal Organizer who, @PathVariable UUID id,
            @RequestBody Without body) {
        events.open(id, who.id(), body.without() == null ? List.of() : body.without());
    }

    @PostMapping("/v1/events/{id}/close")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void close(@AuthenticationPrincipal Organizer who, @PathVariable UUID id) {
        events.close(id, who.id());
    }

    @PostMapping("/v1/events/{id}/conclude")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void conclude(@AuthenticationPrincipal Organizer who, @PathVariable UUID id) {
        investigation.conclude(id, who.id());
    }

    // What is scanned

    @GetMapping(value = "/v1/events/{id}/codes/event.png", produces = MediaType.IMAGE_PNG_VALUE)
    byte[] eventCode(@AuthenticationPrincipal Organizer who, @PathVariable UUID id) {
        requireSealed(events.find(id, who.id()));
        try {
            return Pictures.png(QrSymbol.ofEvent(events.signedManifest(id)));
        } catch (IllegalArgumentException e) {
            throw new Refusal(Code.TOO_LARGE, "EVENT_CODE",
                    "the event is too large for one code, use the file");
        }
    }

    /** The same as the code, for phones that open a file. */
    @GetMapping(value = "/v1/events/{id}/codes/event.file",
            produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    ResponseEntity<byte[]> eventFile(
            @AuthenticationPrincipal Organizer who, @PathVariable UUID id) {
        requireSealed(events.find(id, who.id()));
        return attachment("event.stl-event", events.signedManifest(id));
    }

    @GetMapping(value = "/v1/events/{id}/codes/start.png", produces = MediaType.IMAGE_PNG_VALUE)
    byte[] startCode(@AuthenticationPrincipal Organizer who, @PathVariable UUID id) {
        return Pictures.png(QrSymbol.of(events.startRecord(events.find(id, who.id()))));
    }

    @GetMapping(value = "/v1/events/{id}/tickets/{number}.png",
            produces = MediaType.IMAGE_PNG_VALUE)
    byte[] ticketCode(@AuthenticationPrincipal Organizer who, @PathVariable UUID id,
            @PathVariable long number) {
        requireSealed(events.find(id, who.id()));
        return Pictures.png(QrSymbol.of(events.ticket(id, number)));
    }

    private boolean fitsOneCode(UUID id) {
        return events.signedManifest(id).length <= LARGEST_EVENT_CODE;
    }

    /** What QR version 20 holds at error correction M. */
    static final int LARGEST_EVENT_CODE = 666;

    // Evidence

    record Taken(List<Intake.Result> batches) {}

    record Refusals(int total, List<RefusedView> scans) {}

    record RefusedView(String phone, long number, long afterSequence, String reason, Long ticket,
            String lane) {}

    record SubmissionView(long id, OffsetDateTime receivedAt, String channel, String outcome,
            String phone, String reason, int newEntries, int repeatedEntries, int newRefusals) {}

    record Note(String text) {}

    /** A file that a phone has saved, or a picture of a code that it shows. */
    @PostMapping("/v1/events/{id}/evidence/files")
    Taken takeFile(@AuthenticationPrincipal Organizer who, @PathVariable UUID id,
            HttpServletRequest request) throws IOException {
        requireSealed(events.find(id, who.id()));
        byte[] body = request.getInputStream().readAllBytes();
        List<Intake.Result> results;
        if (isPicture(request)) {
            results = intake.take(id, Channel.PICTURE, List.of(Pictures.read(body)));
        } else {
            try {
                results = intake.take(id, Channel.FILE, EvidenceFile.read(body));
            } catch (EvidenceException e) {
                throw new Refusal(Code.WRONG_CONTENT, e.problem().name(),
                        "this is not a file with evidence");
            }
        }
        investigation.examine(id, who.id());
        return new Taken(results);
    }

    @GetMapping("/v1/events/{id}/submissions")
    List<SubmissionView> submissions(
            @AuthenticationPrincipal Organizer who, @PathVariable UUID id) {
        events.find(id, who.id());
        return intake.submissions(id).stream().map(one -> new SubmissionView(one.id(),
                one.receivedAt(), one.channel(), one.outcome().name(),
                one.device() == null ? null : Events.nameOf(one.device()), one.reason(),
                one.newEntries(), one.repeatedEntries(), one.newRefusals())).toList();
    }

    @GetMapping("/v1/events/{id}/refusals")
    Refusals refusals(@AuthenticationPrincipal Organizer who, @PathVariable UUID id) {
        EventManifest manifest = requireSealed(events.find(id, who.id())).manifest();
        return new Refusals(refused(id).total(), intake.refusals(id, MOST_REFUSALS).stream()
                .map(one -> new RefusedView(Events.nameOf(one.device()), one.number(),
                        one.afterSequence(), one.reason(), one.ticket(),
                        one.ticket() == null || !manifest.hasTicket(one.ticket()) ? null
                                : manifest.groupOfTicket(one.ticket()).label()))
                .toList());
    }

    @GetMapping("/v1/events/{id}/journals/{device}")
    List<EntryView> journal(@AuthenticationPrincipal Organizer who, @PathVariable UUID id,
            @PathVariable int device, @RequestParam(defaultValue = "0") long after) {
        EventManifest manifest = requireSealed(events.find(id, who.id())).manifest();
        return entries.of(id, manifest, device, after, MOST_ENTRIES);
    }

    /** The whole result: how it adds up, by phone and by lane, and what stands in the way. */
    @GetMapping("/v1/events/{id}/reconciliation")
    EventView reconciliation(@AuthenticationPrincipal Organizer who, @PathVariable UUID id)
            throws ProtocolException {
        requireSealed(events.find(id, who.id()));
        return sealed(id, who.id());
    }

    // Incidents

    record IncidentRow(IncidentView incident, Investigation.State state) {}

    @GetMapping("/v1/events/{id}/incidents")
    List<IncidentRow> incidents(@AuthenticationPrincipal Organizer who, @PathVariable UUID id) {
        requireSealed(events.find(id, who.id()));
        investigation.examine(id, who.id());
        return investigation.all(id).stream()
                .map(one -> new IncidentRow(one.incident(), one.state())).toList();
    }

    @GetMapping("/v1/events/{id}/incidents/{key}")
    IncidentDetail incident(@AuthenticationPrincipal Organizer who, @PathVariable UUID id,
            @PathVariable String key) {
        EventManifest manifest = requireSealed(events.find(id, who.id())).manifest();
        investigation.examine(id, who.id());
        Investigation.Known known = investigation.find(id, key);
        return new IncidentDetail(known.incident(), known.state(),
                entries.of(id, manifest, known.incident().evidence()), history.of(id, key));
    }

    @PostMapping("/v1/events/{id}/incidents/{key}/notes")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void comment(@AuthenticationPrincipal Organizer who, @PathVariable UUID id,
            @PathVariable String key, @RequestBody Note note) {
        investigation.comment(id, who.id(), key, note.text());
    }

    @GetMapping("/v1/events/{id}/history")
    List<History.Item> history(@AuthenticationPrincipal Organizer who, @PathVariable UUID id) {
        events.find(id, who.id());
        return history.of(id);
    }

    /** Everything that is needed to check the result without this server. */
    record Export(EventView event, String manifest, List<ExportedJournal> journals,
            List<IncidentRow> incidents, List<History.Item> history, Refusals refusals,
            List<SubmissionView> submissions) {}

    record ExportedJournal(String phone, List<ExportedEntry> entries, List<String> finalHeads) {}

    record ExportedEntry(long sequence, String kind, String operationId, String body, String digest) {}

    @GetMapping(value = "/v1/events/{id}/export", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<byte[]> export(@AuthenticationPrincipal Organizer who, @PathVariable UUID id) {
        return attachment("event-" + id + ".json", exported(who, id));
    }

    /** @param export SHA-256 of the export that the organizer has saved, in hexadecimal */
    record Removal(String export) {}

    @PostMapping("/v1/events/{id}/removal")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@AuthenticationPrincipal Organizer who, @PathVariable UUID id,
            @RequestBody Removal body) {
        requireSealed(events.find(id, who.id()));
        if (body.export() == null || !body.export().matches("[0-9a-f]{64}")) {
            throw new Refusal(Code.INVALID_REQUEST, "save the export first, and say what its digest is");
        }
        events.remove(id, who.id(), HexFormat.of().parseHex(body.export()), () -> exported(who, id));
    }

    /** The same bytes as long as nothing has happened to the event. */
    private byte[] exported(Organizer who, UUID id) {
        requireSealed(events.find(id, who.id()));
        HexFormat hex = HexFormat.of();
        EventView event;
        try {
            event = sealed(id, who.id());
        } catch (ProtocolException e) {
            throw new IllegalStateException("a stored record cannot be read", e);
        }
        List<ExportedJournal> journals = intake.evidence(id).entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(one -> new ExportedJournal(Events.nameOf(one.getKey()),
                        one.getValue().entries().stream()
                                .sorted(Comparator.comparingLong(JournalEntry::sequence)
                                        .thenComparing(entry -> entry.digest().toString()))
                                .map(entry -> new ExportedEntry(entry.sequence(), entry.kind().name(),
                                        entry.operationId().toString(),
                                        hex.formatHex(entry.body().toByteArray()),
                                        entry.digest().toString())).toList(),
                        one.getValue().finalHeads().stream()
                                .map(head -> hex.formatHex(head.encoded())).toList()))
                .toList();
        return json.writeValueAsBytes(new Export(event, hex.formatHex(events.signedManifest(id)), journals,
                        incidents(who, id), history.of(id), refusals(who, id), submissions(who, id)));
    }

    private static Event requireSealed(Event event) {
        if (event.manifest() == null) {
            throw new Refusal(Code.WRONG_PHASE, event.phase().name(), "the event is not sealed");
        }
        return event;
    }

    private static boolean isPicture(HttpServletRequest request) {
        String type = request.getContentType();
        return type != null && type.startsWith("image/");
    }

    private static byte[] content(HttpServletRequest request) throws IOException {
        byte[] body = request.getInputStream().readAllBytes();
        return isPicture(request) ? Pictures.read(body) : body;
    }

    private static ResponseEntity<byte[]> attachment(String name, byte[] content) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.attachment().filename(name).build().toString()).body(content);
    }
}
