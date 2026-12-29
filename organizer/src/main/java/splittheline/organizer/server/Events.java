package splittheline.organizer.server;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.LongStream;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import splittheline.core.Device;
import splittheline.core.EventManifest;
import splittheline.core.EventStart;
import splittheline.core.Fingerprint;
import splittheline.core.ProtocolException;
import splittheline.core.RecordSigner;
import splittheline.core.SignedManifest;
import splittheline.core.Ticket;
import splittheline.core.TicketGroup;
import splittheline.organizer.server.Refusal.Code;

/**
 * Events from the first draft to the end. Every change locks the event's row first, so that two of them
 * can never be decided on the same state.
 */
@Component
class Events {
    enum Phase { DRAFT, SEALED, OPEN, CLOSING, CONCLUDED }

    /** @param manifest null for a draft */
    record Event(
            UUID id, String name, Phase phase, int tickets, int maxTransfers, OffsetDateTime createdAt,
            EventManifest manifest, long evidenceRevision, long examinedRevision) {}

    /** @param key null until the phone is registered */
    record Phone(int device, Device.Role role, PublicKey key, OffsetDateTime heardAt) {}

    record Lane(int position, String label, int owner) {}

    /** What an organizer decides before phones are registered. Phones are numbered from 1, scanners first. */
    record Plan(String name, int tickets, int maxTransfers, int scanners, int spares, List<Lane> lanes) {}

    private static final int MOST_PHONES = 200;
    private static final int TICKETS_PER_INSERT = 1_000;

    private final JdbcClient sql;
    private final JdbcTemplate batches;
    private final IssuerKeys keys;
    private final OrganizerSettings settings;
    private final History history;

    Events(JdbcClient sql, JdbcTemplate batches, IssuerKeys keys, OrganizerSettings settings,
            History history) {
        this.sql = sql;
        this.batches = batches;
        this.keys = keys;
        this.settings = settings;
        this.history = history;
    }

    List<Event> of(long organizer) {
        return sql.sql("SELECT * FROM event WHERE organizer_id = :organizer ORDER BY created_at DESC, id")
                .param("organizer", organizer).query(Events::event).list();
    }

    /** Whether it does not exist or belongs to somebody else makes no difference to who is asking. */
    Event find(UUID id, long organizer) {
        return sql.sql("SELECT * FROM event WHERE id = :id AND organizer_id = :organizer")
                .param("id", id).param("organizer", organizer).query(Events::event).optional()
                .orElseThrow(Events::unknown);
    }

    /** For a phone, which proves in another way that it belongs to the event. */
    Optional<Event> findSealed(UUID id) {
        return sql.sql("SELECT * FROM event WHERE id = :id AND manifest IS NOT NULL")
                .param("id", id).query(Events::event).optional();
    }

    /** The same as {@link #find}, and nobody else can change the event until this transaction ends. */
    Event lock(UUID id, long organizer) {
        sql.sql("SELECT 1 FROM event WHERE id = :id AND organizer_id = :organizer FOR UPDATE")
                .param("id", id).param("organizer", organizer).query(Integer.class).optional()
                .orElseThrow(Events::unknown);
        return find(id, organizer);
    }

    private static Refusal unknown() {
        return new Refusal(Code.NOT_FOUND, "there is no such event");
    }

    List<Phone> phones(UUID event) {
        return sql.sql("SELECT device, role, public_key, heard_at FROM phone WHERE event_id = :event"
                + " ORDER BY device").param("event", event)
                .query((row, n) -> new Phone(row.getInt(1), Device.Role.valueOf(row.getString(2)),
                        row.getBytes(3) == null ? null : key(row.getBytes(3)),
                        row.getObject(4, OffsetDateTime.class)))
                .list();
    }

    List<Lane> lanes(UUID event) {
        return sql.sql("SELECT position, label, owner FROM lane WHERE event_id = :event"
                + " ORDER BY position").param("event", event)
                .query((row, n) -> new Lane(row.getInt(1), row.getString(2), row.getInt(3))).list();
    }

    // Drafts

    @Transactional
    UUID create(long organizer, Plan plan) {
        UUID id = UUID.randomUUID();
        check(id, plan);
        sql.sql("INSERT INTO event (id, organizer_id, name, tickets, max_transfers)"
                        + " VALUES (:id, :organizer, :name, :tickets, :transfers)")
                .param("id", id).param("organizer", organizer).param("name", plan.name())
                .param("tickets", plan.tickets()).param("transfers", plan.maxTransfers()).update();
        writePlan(id, plan, Map.of());
        history.add(id, null, "CREATED", 0, organizer, null);
        return id;
    }

    /** Phones that keep their place and role stay registered. */
    @Transactional
    void change(UUID id, long organizer, Plan plan) {
        Event event = lock(id, organizer);
        require(event, Phase.DRAFT);
        check(id, plan);
        Map<Integer, Phone> registered = new TreeMap<>();
        phones(id).forEach(phone -> registered.put(phone.device(), phone));
        sql.sql("UPDATE event SET name = :name, tickets = :tickets, max_transfers = :transfers"
                        + " WHERE id = :id").param("id", id).param("name", plan.name())
                .param("tickets", plan.tickets()).param("transfers", plan.maxTransfers()).update();
        sql.sql("DELETE FROM lane WHERE event_id = :id").param("id", id).update();
        sql.sql("DELETE FROM phone WHERE event_id = :id").param("id", id).update();
        writePlan(id, plan, registered);
    }

    private void writePlan(UUID id, Plan plan, Map<Integer, Phone> registered) {
        for (Device phone : devices(plan)) {
            Phone earlier = registered.get(phone.id());
            boolean same = earlier != null && earlier.role() == phone.role() && earlier.key() != null;
            sql.sql("INSERT INTO phone (event_id, device, role, public_key)"
                            + " VALUES (:event, :device, :role, :key)")
                    .param("event", id).param("device", phone.id())
                    .param("role", phone.role().name())
                    .param("key", same ? earlier.key().getEncoded() : null, java.sql.Types.BINARY)
                    .update();
        }
        for (Lane lane : plan.lanes()) {
            sql.sql("INSERT INTO lane (event_id, position, label, owner)"
                            + " VALUES (:event, :position, :label, :owner)")
                    .param("event", id).param("position", lane.position())
                    .param("label", lane.label()).param("owner", lane.owner()).update();
        }
    }

    @Transactional
    void discard(UUID id, long organizer) {
        require(lock(id, organizer), Phase.DRAFT);
        sql.sql("DELETE FROM event WHERE id = :id").param("id", id).update();
    }

    /**
     * Removes an event that is over, with everything about it and the key that signed its tickets.
     *
     * @param exportDigest of what the organizer has saved, which has to be everything that there is
     * @param current the export as it would be now, asked for while nothing can be added to the event
     */
    @Transactional
    void remove(UUID id, long organizer, byte[] exportDigest, Supplier<byte[]> current) {
        Event event = lock(id, organizer);
        if (event.phase() != Phase.CLOSING && event.phase() != Phase.CONCLUDED) {
            throw new Refusal(Code.WRONG_PHASE, event.phase().name(), "the event is not over");
        }
        if (!Arrays.equals(Intake.sha256(current.get()), exportDigest)) {
            throw new Refusal(Code.EXPORT_OUT_OF_DATE, "this is not the event's current export");
        }
        sql.sql("SELECT set_config('organizer.removing', :id, true)").param("id", id.toString())
                .query(String.class).single();
        for (String table : List.of("incident", "conclusion", "history", "refused_scan", "final_head",
                "journal_entry", "submission", "ticket", "lane", "phone")) {
            sql.sql("DELETE FROM " + table + " WHERE event_id = :id").param("id", id).update();
        }
        sql.sql("DELETE FROM event WHERE id = :id").param("id", id).update();
        sql.sql("INSERT INTO removed_event (id, organizer_id, export_digest)"
                        + " VALUES (:id, :organizer, :digest)")
                .param("id", id).param("organizer", organizer).param("digest", exportDigest).update();
        sql.sql("SELECT set_config('organizer.removing', '', true)").query(String.class).single();
    }

    /** Asks the protocol itself, with keys that are thrown away, so that sealing cannot fail later. */
    private void check(UUID id, Plan plan) {
        String name = plan.name();
        if (name == null || name.isBlank() || name.length() > 80) {
            throw new Refusal(Code.INVALID_REQUEST, "NAME", "an event has a name of up to 80 characters");
        }
        if (plan.tickets() > settings.largestEvent()) {
            throw new Refusal(Code.INVALID_REQUEST, "BAD_TICKET_COUNT",
                    "an event has at most " + settings.largestEvent() + " tickets");
        }
        if (plan.scanners() < 1 || plan.spares() < 0 || plan.scanners() + plan.spares() > MOST_PHONES) {
            throw new Refusal(Code.INVALID_REQUEST, "PHONES",
                    "an event has 1 to " + MOST_PHONES + " phones, at least one of them a scanner");
        }
        if (plan.lanes() == null) {
            throw new Refusal(Code.INVALID_REQUEST, "BAD_GROUPS", "an event has lanes");
        }
        try {
            manifest(id, plan.tickets(), plan.maxTransfers(), IssuerKeys.generate().getPublic(),
                    devices(plan), plan.lanes());
        } catch (ProtocolException e) {
            throw new Refusal(Code.INVALID_REQUEST, e.reason().name(), "the plan breaks a rule");
        }
    }

    private static List<Device> devices(Plan plan) {
        List<Device> devices = new ArrayList<>();
        for (int id = 1; id <= plan.scanners() + plan.spares(); id++) {
            devices.add(new Device(id, id <= plan.scanners() ? Device.Role.SCANNER : Device.Role.SPARE,
                    IssuerKeys.generate().getPublic()));
        }
        return devices;
    }

    private static EventManifest manifest(
            UUID id, int tickets, int maxTransfers, PublicKey issuer, List<Device> devices,
            List<Lane> lanes) throws ProtocolException {
        return EventManifest.create(id, tickets, maxTransfers, issuer, devices, lanes.stream()
                .map(lane -> TicketGroup.of(lane.position(), lane.label(), lane.owner(), tickets))
                .toList());
    }

    // Phones

    /** @param encoded the phone's public key as it shows it */
    @Transactional
    void register(UUID id, long organizer, int device, byte[] encoded) {
        require(lock(id, organizer), Phase.DRAFT);
        register(id, device, encoded);
        history.add(id, null, "PHONE_REGISTERED", 0, organizer, nameOf(device));
    }

    /** A phone that registers itself with a pairing code, which is where the permission comes from. */
    @Transactional
    void registerPaired(UUID id, int device, byte[] encoded) {
        String phase = sql.sql("SELECT phase FROM event WHERE id = :id FOR UPDATE")
                .param("id", id).query(String.class).optional().orElseThrow(Events::unknown);
        if (!phase.equals(Phase.DRAFT.name())) {
            throw new Refusal(Code.WRONG_PHASE, phase, "the event is sealed");
        }
        register(id, device, encoded);
        history.add(id, null, "PHONE_REGISTERED", 0, null, nameOf(device));
    }

    private void register(UUID id, int device, byte[] encoded) {
        PublicKey key;
        try {
            key = key(encoded);
            Fingerprint.of(key);
        } catch (Refusal | ProtocolException e) {
            throw new Refusal(Code.WRONG_CONTENT, "BAD_KEY", "this is not the code of a phone");
        }
        try {
            int changed = sql.sql("UPDATE phone SET public_key = :key"
                            + " WHERE event_id = :event AND device = :device AND public_key IS NULL")
                    .param("key", key.getEncoded()).param("event", id).param("device", device).update();
            if (changed == 0) {
                boolean exists = phones(id).stream().anyMatch(phone -> phone.device() == device);
                throw exists
                        ? new Refusal(Code.PHONE_ALREADY_REGISTERED, "PLACE", "this place is taken")
                        : new Refusal(Code.NOT_FOUND, "there is no such place");
            }
        } catch (DuplicateKeyException e) {
            throw new Refusal(Code.PHONE_ALREADY_REGISTERED, "PHONE",
                    "this phone is registered for another place");
        }
    }

    @Transactional
    void unregister(UUID id, long organizer, int device) {
        require(lock(id, organizer), Phase.DRAFT);
        sql.sql("UPDATE phone SET public_key = NULL WHERE event_id = :event AND device = :device")
                .param("event", id).param("device", device).update();
    }

    static PublicKey key(byte[] encoded) {
        try {
            return KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(encoded));
        } catch (GeneralSecurityException e) {
            throw new Refusal(Code.WRONG_CONTENT, "BAD_KEY", "this is not a public key");
        }
    }

    // Lifecycle

    /** Signs the manifest and issues every ticket. From here on the plan cannot be changed. */
    @Transactional
    void seal(UUID id, long organizer) {
        Event event = lock(id, organizer);
        require(event, Phase.DRAFT);
        List<Phone> phones = phones(id);
        String missing = String.join(" ", phones.stream().filter(phone -> phone.key() == null)
                .map(phone -> nameOf(phone.device())).toList());
        if (!missing.isEmpty()) {
            throw new Refusal(Code.PHONES_MISSING, missing, "every phone has to be registered first");
        }
        KeyPair issuer = IssuerKeys.generate();
        RecordSigner signer = RecordSigner.with(issuer.getPrivate());
        EventManifest manifest;
        byte[] signed;
        byte[] start;
        try {
            manifest = manifest(id, event.tickets(), event.maxTransfers(), issuer.getPublic(),
                    phones.stream().map(phone -> new Device(phone.device(), phone.role(), phone.key()))
                            .toList(),
                    lanes(id));
            signed = SignedManifest.sign(manifest, signer).encoded();
            start = EventStart.create(manifest, signer).encoded();
        } catch (ProtocolException e) {
            throw new Refusal(Code.INVALID_REQUEST, e.reason().name(), "the plan breaks a rule");
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("cannot sign the event", e);
        }
        issue(manifest, signer);
        sql.sql("UPDATE event SET phase = 'SEALED', manifest = :manifest, start_record = :start,"
                        + " issuer_key = :key WHERE id = :id")
                .param("manifest", signed).param("start", start)
                .param("key", keys.encrypt(issuer.getPrivate(), id)).param("id", id).update();
        history.add(id, null, "SEALED", 0, organizer, null);
    }

    private void issue(EventManifest manifest, RecordSigner signer) {
        for (long first = 1; first <= manifest.ticketCount(); first += TICKETS_PER_INSERT) {
            long last = Math.min(manifest.ticketCount(), first + TICKETS_PER_INSERT - 1);
            List<Object[]> rows = LongStream.rangeClosed(first, last).parallel().mapToObj(number -> {
                try {
                    return new Object[] {manifest.eventId(), number,
                            Ticket.issue(manifest, number, signer).encoded()};
                } catch (GeneralSecurityException | ProtocolException e) {
                    throw new IllegalStateException("cannot issue a ticket", e);
                }
            }).toList();
            batches.batchUpdate(
                    "INSERT INTO ticket (event_id, number, envelope) VALUES (?, ?, ?)", rows);
        }
    }

    /**
     * Releases the opening code. A phone that has not shown that it has joined may have scanned nothing
     * at all, so whoever opens without one has to name it.
     *
     * @param without phones that are known not to be ready
     */
    @Transactional
    void open(UUID id, long organizer, List<Integer> without) {
        require(lock(id, organizer), Phase.SEALED);
        List<Integer> silent = phones(id).stream().filter(phone -> phone.heardAt() == null)
                .map(Phone::device).toList();
        if (!silent.stream().sorted().toList().equals(without.stream().sorted().distinct().toList())) {
            throw new Refusal(Code.PHONES_NOT_READY,
                    String.join(" ", silent.stream().map(Events::nameOf).toList()),
                    "these phones have not shown that they are ready");
        }
        phase(id, Phase.OPEN);
        history.add(id, null, "OPENED", 0, organizer, silent.isEmpty() ? null
                : String.join(" ", silent.stream().map(Events::nameOf).toList()));
    }

    /** Asks for the evidence. It cannot stop a phone that is somewhere else and offline. */
    @Transactional
    void close(UUID id, long organizer) {
        Event event = lock(id, organizer);
        require(event, Phase.OPEN);
        phase(id, Phase.CLOSING);
        // What was only to be expected while the doors were open is missing from now on.
        sql.sql("UPDATE event SET examined_revision = -1 WHERE id = :id").param("id", id).update();
        history.add(id, null, "CLOSING", event.evidenceRevision(), organizer, null);
    }

    void phase(UUID id, Phase phase) {
        sql.sql("UPDATE event SET phase = :phase WHERE id = :id")
                .param("phase", phase.name()).param("id", id).update();
    }

    static void require(Event event, Phase phase) {
        if (event.phase() != phase) {
            throw new Refusal(Code.WRONG_PHASE, event.phase().name(),
                    "this is only possible while the event is " + phase);
        }
    }

    // What phones and people scan

    byte[] signedManifest(UUID id) {
        return sql.sql("SELECT manifest FROM event WHERE id = :id").param("id", id)
                .query(byte[].class).single();
    }

    /** Not before the event is open, so that nobody can open a phone too early. */
    byte[] startRecord(Event event) {
        if (event.phase() == Phase.DRAFT || event.phase() == Phase.SEALED) {
            throw new Refusal(Code.WRONG_PHASE, event.phase().name(), "the event is not open");
        }
        return sql.sql("SELECT start_record FROM event WHERE id = :id").param("id", event.id())
                .query(byte[].class).single();
    }

    byte[] ticket(UUID id, long number) {
        return sql.sql("SELECT envelope FROM ticket WHERE event_id = :id AND number = :number")
                .param("id", id).param("number", number).query(byte[].class).optional()
                .orElseThrow(() -> new Refusal(Code.NOT_FOUND, "there is no such ticket"));
    }

    static String nameOf(int device) {
        return device >= 1 && device <= 26
                ? String.valueOf((char) ('A' + device - 1)) : String.valueOf(device);
    }

    private static Event event(ResultSet row, int n) throws SQLException {
        byte[] manifest = row.getBytes("manifest");
        try {
            return new Event(row.getObject("id", UUID.class), row.getString("name"),
                    Phase.valueOf(row.getString("phase")), row.getInt("tickets"),
                    row.getInt("max_transfers"), row.getObject("created_at", OffsetDateTime.class),
                    manifest == null ? null : SignedManifest.decode(manifest).manifest(),
                    row.getLong("evidence_revision"), row.getLong("examined_revision"));
        } catch (ProtocolException e) {
            throw new IllegalStateException("a stored manifest is damaged", e);
        }
    }
}
