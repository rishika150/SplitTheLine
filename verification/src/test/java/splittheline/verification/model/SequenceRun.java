package splittheline.verification.model;

import static splittheline.verification.model.Violation.require;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import splittheline.core.Bytes;
import splittheline.core.Grant;
import splittheline.core.GrantChain;
import splittheline.core.ProtocolException;
import splittheline.core.RecordSigner;
import splittheline.core.SignedGrant;
import splittheline.core.UsedBitmap;
import splittheline.core.Venue;
import splittheline.core.scanner.Command;
import splittheline.core.scanner.Decision;
import splittheline.core.scanner.LocalSnapshot;
import splittheline.core.scanner.LocalSnapshot.GroupView;
import splittheline.core.scanner.LocalSnapshot.Status;
import splittheline.core.scanner.NonceSource;
import splittheline.core.scanner.Outcome;
import splittheline.core.scanner.Phase;
import splittheline.core.scanner.RecoveryException;
import splittheline.core.scanner.Scanner;
import splittheline.core.scanner.ScannerStore;
import splittheline.core.scanner.StoreException;
import splittheline.sqlite.SqliteScannerStore;
import splittheline.verification.FaultyStore;
import splittheline.verification.model.ReferenceModel.DeviceFacts;
import splittheline.verification.model.ReferenceModel.GrantName;
import splittheline.verification.model.ReferenceModel.RequestName;
import splittheline.verification.model.Step.Fault;
import splittheline.verification.model.Step.Op;

/**
 * Runs one sequence on real engines, each with its own SQLite file, and passes real signed messages
 * between them. After every step it compares the device with the model. Separately from the model, it
 * checks the safety rules on nothing but what the devices themselves have answered and stored.
 */
final class SequenceRun implements AutoCloseable {
    private final Setting setting;
    private final Path directory;
    private final UnaryOperator<ScannerStore> storage;
    private final Statistics statistics;
    private final boolean predicting;
    private final Venue venue;
    private final Venue otherVenue;
    private final ReferenceModel model;

    private final Map<Integer, Station> stations = new HashMap<>();
    private final Map<RequestName, Bytes> requests = new HashMap<>();
    private final Map<GrantName, Bytes> grants = new HashMap<>();
    private final Map<GrantName, Bytes> receipts = new HashMap<>();
    private final Map<Integer, LocalSnapshot> latest = new HashMap<>();
    /** Every ticket for which some device has answered that a person may enter. */
    private final Set<Integer> letIn = new HashSet<>();

    /**
     * @param storage wraps each device's store, for trying out unsafe ones
     * @param predicting whether to compare with the model, or to rely on the safety rules alone
     */
    SequenceRun(
            Setting setting, Path parent, UnaryOperator<ScannerStore> storage,
            Statistics statistics, boolean predicting) throws IOException {
        this.setting = setting;
        this.directory = Files.createTempDirectory(parent, "sequence");
        this.storage = storage;
        this.statistics = statistics;
        this.predicting = predicting;
        this.venue = venue();
        this.otherVenue = venue();
        this.model = new ReferenceModel(setting);
    }

    private Venue venue() {
        return new Venue(UUID.randomUUID(), setting.tickets(), setting.scanners(),
                setting.spares(), setting.maxTransfers());
    }

    void run(List<Step> steps) {
        int number = 0;
        for (Step step : steps) {
            number++;
            if (!isPossible(step)) {
                statistics.count("steps left out");
                continue;
            }
            try {
                take(step);
            } catch (Violation e) {
                throw new Violation("step " + number + " (" + step + "): " + e.getMessage(), e);
            } catch (StoreException | RecoveryException | ProtocolException e) {
                throw new Violation("step " + number + " (" + step + "): " + e, e);
            }
        }
        try {
            finish();
        } catch (StoreException | RecoveryException | ProtocolException e) {
            throw new Violation("after the last step: " + e, e);
        }
    }

    /** Whether the message that the step delivers exists. */
    private boolean isPossible(Step step) {
        GrantName grant = new GrantName(step.first(), step.second());
        return switch (step.op()) {
            case EXPORT -> requests.containsKey(
                    new RequestName(step.first(), step.second(), step.third()));
            case IMPORT, IMPORT_DAMAGED -> grants.containsKey(grant);
            case ACKNOWLEDGE -> receipts.containsKey(grant);
            default -> true;
        };
    }

    private void take(Step step) throws StoreException, RecoveryException, ProtocolException {
        Station station = station(step.device());
        Outcome expected = predicting ? model.apply(step) : null;
        if (step.op() == Op.RESTART) {
            station.restart(Venue.signer(step.device()));
            statistics.count("command RESTART");
            compare(step.device(), step, null);
            return;
        }
        Decision decision = station.execute(step);
        statistics.count("command " + step.op() + " " + decision.outcome());
        if (step.op() != Op.START) {
            statistics.count("answers, apart from START, that were "
                    + decision.outcome().kind());
        }
        if (step.fault() != Fault.NONE) {
            statistics.count("fault " + step.fault());
        }
        require(!predicting || decision.outcome() == expected,
                "expected " + expected + " but got " + decision.outcome());
        keepMessage(step, decision);
        if (decision.admits()) {
            require(letIn.add(step.first()), "ticket " + step.first() + " was admitted twice");
        }
        if (decision.outcome() == Outcome.ALREADY_IMPORTED) {
            Status status = statusOf(latest.get(step.device()).group(step.first()).orElse(null));
            statistics.count("repeated grant delivered while " + status);
        }
        compare(step.device(), step, decision);
    }

    /** A message that is shown again has to be the same, byte for byte. */
    private void keepMessage(Step step, Decision decision) throws ProtocolException {
        if (!decision.message().isPresent() || decision.outcome() == Outcome.CLOSED
                || decision.outcome() == Outcome.ALREADY_CLOSED) {
            return;
        }
        Bytes message = decision.message().get();
        Bytes earlier = switch (step.op()) {
            case REQUEST -> requests.putIfAbsent(
                    new RequestName(step.first(), step.second(), step.device()), message);
            case EXPORT -> grants.putIfAbsent(
                    new GrantName(step.first(),
                            GrantChain.decode(message.toByteArray()).hops().size()), message);
            case IMPORT -> receipts.putIfAbsent(
                    new GrantName(step.first(), step.second()), message);
            default -> throw new Violation("unexpected message");
        };
        require(!predicting || earlier == null || earlier.equals(message),
                "the message has changed");
    }

    private void compare(int device, Step step, Decision decision) throws StoreException {
        LocalSnapshot now = stations.get(device).scanner.snapshot();
        if (predicting) {
            compareWithModel(device, now);
        }
        LocalSnapshot before = latest.put(device, now);
        if (before != null) {
            checkProgress(before, now, step, decision);
        }
        checkHolders();
    }

    private void compareWithModel(int id, LocalSnapshot snapshot) {
        DeviceFacts facts = model.devices.get(id);
        Phase phase = facts.closed ? Phase.CLOSED : facts.started ? Phase.OPEN : Phase.READY;
        require(snapshot.phase() == phase, "the phase is " + snapshot.phase());
        require(snapshot.finalHead().isPresent() == facts.closed, "wrong final head");
        Integer last = facts.admitted.isEmpty()
                ? null : facts.admitted.get(facts.admitted.size() - 1);
        require(snapshot.lastAdmission().map(Long::intValue).equals(
                java.util.Optional.ofNullable(last)), "wrong last admission");
        for (int group = 0; group < setting.groups(); group++) {
            GroupView view = snapshot.group(group).orElse(null);
            require(statusOf(view) == expectedStatus(id, facts, group),
                    "group " + group + " is " + statusOf(view));
            if (facts.status(group) != ReferenceModel.Status.NONE) {
                require(tickets(view).equals(facts.used.get(group)),
                        "group " + group + " has used tickets " + tickets(view));
            }
        }
    }

    private Status expectedStatus(int id, DeviceFacts facts, int group) {
        return switch (facts.status(group)) {
            case LIVE -> Status.ACTIVE;
            case GIVEN_UP -> facts.confirmed.contains(group)
                    ? Status.SENT_CONFIRMED : Status.SENT_UNCONFIRMED;
            case NONE -> model.requests.stream().anyMatch(request ->
                    request.group() == group && request.recipient() == id)
                    ? Status.REQUESTED : null;
        };
    }

    private void checkProgress(
            LocalSnapshot before, LocalSnapshot now, Step step, Decision decision) {
        boolean admission = step.op() == Op.ADMIT || step.op() == Op.ADMIT_FORGED
                || step.op() == Op.ADMIT_FOREIGN;
        long concerned = admission ? setting.groupOf(step.first()) : step.first();
        for (GroupView old : before.groups()) {
            GroupView current = now.group(old.group().index()).orElse(null);
            require(current != null, "a group's record has disappeared");
            if (old.group().index() != concerned) {
                require(current.equals(old), "an unrelated group has changed");
            }
            require(!old.status().name().startsWith("SENT")
                    || current.status().name().startsWith("SENT"), "a group has come back");
            require(!old.used().isPresent() || tickets(current).containsAll(tickets(old)),
                    "a used ticket has become unused");
        }
        boolean certainlyIdle = decision == null || decision.outcome().kind() != Outcome.Kind.DONE
                && (step.fault() == Fault.NONE || step.fault() == Fault.LOST);
        if (certainlyIdle) {
            require(now.equals(before), "a command without effect has changed something");
        } else if (decision.outcome().kind() == Outcome.Kind.DONE) {
            require(now.journalLength() == before.journalLength() + 1, "wrong journal length");
        }
    }

    /** Uses only what the devices report about themselves. */
    private void checkHolders() {
        for (int group = 0; group < setting.groups(); group++) {
            int holders = 0;
            for (LocalSnapshot snapshot : latest.values()) {
                GroupView view = snapshot.group(group).orElse(null);
                if (statusOf(view) == Status.ACTIVE) {
                    holders++;
                    Set<Integer> used = tickets(view);
                    for (int ticket : letIn) {
                        require(setting.groupOf(ticket) != group || used.contains(ticket),
                                "the holder does not know that " + ticket + " was used");
                    }
                }
            }
            require(holders <= 1, "group " + group + " has " + holders + " holders");
        }
    }

    /** Restarts everyone, which also checks their journals, and adds up all admissions. */
    private void finish() throws StoreException, RecoveryException, ProtocolException {
        Set<Long> recorded = new HashSet<>();
        for (Map.Entry<Integer, Station> entry : stations.entrySet()) {
            Station station = entry.getValue();
            LocalSnapshot before = latest.get(entry.getKey());
            station.restart(Venue.signer(entry.getKey()));
            LocalSnapshot after = station.scanner.snapshot();
            require(after.equals(before), "a restart has changed device " + entry.getKey());
            for (long ticket : station.store.read(tx -> tx.admissions())) {
                require(recorded.add(ticket), "ticket " + ticket + " is on record twice");
            }
        }
        for (int ticket : letIn) {
            require(recorded.contains((long) ticket), "ticket " + ticket + " is not on record");
        }
        for (Bytes grant : grants.values()) {
            checkPath(GrantChain.decode(grant.toByteArray()));
        }
        statistics.count("devices " + String.format("%02d", setting.devices()));
        int longest = grants.keySet().stream().mapToInt(GrantName::hop).max().orElse(0);
        statistics.count("sequences whose longest path has " + longest + " transfers");
        for (GrantName name : receipts.keySet()) {
            statistics.count("transfers completed at hop " + name.hop());
        }
        statistics.count("sequences");
    }

    private void checkPath(GrantChain chain) {
        require(chain.hops().size() <= setting.maxTransfers(), "too many transfers");
        Set<Integer> holders = new HashSet<>();
        holders.add(chain.hops().get(0).grant().source());
        for (SignedGrant hop : chain.hops()) {
            require(holders.add(hop.grant().destination()), "a group went back");
        }
    }

    private static Status statusOf(GroupView view) {
        return view == null ? null : view.status();
    }

    private Set<Integer> tickets(GroupView view) {
        Set<Integer> tickets = new TreeSet<>();
        UsedBitmap used = view.used().orElse(UsedBitmap.empty());
        byte[] bits = used.toByteArray();
        for (int position = 0; position < 8 * bits.length; position++) {
            if ((bits[position / 8] >> position % 8 & 1) == 1) {
                tickets.add(setting.firstTicket((int) view.group().index()) + position);
            }
        }
        return tickets;
    }

    private Station station(int id) throws StoreException, RecoveryException {
        Station station = stations.get(id);
        if (station == null) {
            station = new Station(id);
            stations.put(id, station);
            require(station.enroll().outcome() == Outcome.ENROLLED, "enrollment failed");
            station.restart(Venue.signer(id));
            latest.put(id, station.scanner.snapshot());
        }
        return station;
    }

    @Override
    public void close() throws StoreException, IOException {
        for (Station station : stations.values()) {
            station.database.close();
        }
        try (Stream<Path> files = Files.walk(directory)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(file);
            }
        }
    }

    /** One device. Only the bytes that a step delivers ever get here from another one. */
    private final class Station {
        private final int id;
        private final Path file;
        private SqliteScannerStore database;
        private FaultyStore store;
        private Scanner scanner;

        Station(int id) throws StoreException {
            this.id = id;
            this.file = directory.resolve("device-" + id + ".db");
            openStore();
        }

        private void openStore() throws StoreException {
            database = SqliteScannerStore.open(file);
            store = new FaultyStore(storage.apply(database));
        }

        Decision enroll() {
            return Scanner.enroll(store, venue.signedManifest().toByteArray(), Venue.issuerKey(),
                    id, Venue.keyOf(id), this::failed);
        }

        /** Every failure in a sequence is one that the sequence asked for. */
        private void failed(Outcome failure, Exception cause) {
            statistics.count("cause recorded for " + failure);
        }

        void restart(RecordSigner signer) throws StoreException, RecoveryException {
            database.close();
            openStore();
            open(signer);
        }

        private void open(RecordSigner signer) throws RecoveryException {
            scanner = Scanner.open(store, signer, NonceSource.secure(), this::failed);
        }

        Decision execute(Step step) throws StoreException, RecoveryException, ProtocolException {
            boolean badKey = step.fault() == Fault.BAD_SIGNATURE;
            if (badKey) {
                open(Venue.signer(id + 1));
            } else if (step.fault() != Fault.NONE) {
                store.failNextWrite(FaultyStore.Fault.valueOf(step.fault().name()));
            }
            try {
                return step.op() == Op.ENROLL_AGAIN ? enroll() : scanner.execute(command(step));
            } finally {
                store.failNextWrite(null);
                if (badKey) {
                    open(Venue.signer(id));
                }
            }
        }

        private Command command(Step step) throws ProtocolException {
            GrantName grant = new GrantName(step.first(), step.second());
            return switch (step.op()) {
                case START -> new Command.Start(venue.start());
                case ADMIT -> new Command.Admit(venue.ticket(step.first()));
                case ADMIT_FORGED -> new Command.Admit(forged(venue.ticket(step.first())));
                case ADMIT_FOREIGN -> new Command.Admit(otherVenue.ticket(step.first()));
                case REQUEST -> new Command.Request(step.first(), step.second());
                case EXPORT -> new Command.Export(requests.get(
                        new RequestName(step.first(), step.second(), step.third())));
                case IMPORT -> new Command.Import(grants.get(grant));
                case IMPORT_DAMAGED -> new Command.Import(damaged(grants.get(grant)));
                case ACKNOWLEDGE -> new Command.Acknowledge(receipts.get(grant));
                case CLOSE -> new Command.Close();
                case ENROLL_AGAIN, RESTART -> throw new IllegalArgumentException();
            };
        }
    }

    private static Bytes forged(Bytes ticket) {
        byte[] bytes = ticket.toByteArray();
        bytes[bytes.length - 1] ^= 0x01;
        return Bytes.of(bytes);
    }

    /** Clears or sets the lowest used bit of the last grant. */
    private static Bytes damaged(Bytes chain) throws ProtocolException {
        byte[] bytes = chain.toByteArray();
        List<SignedGrant> hops = GrantChain.decode(bytes).hops();
        int bitmap = 1 + Grant.SIZE - UsedBitmap.SIZE;
        if (hops.size() == 2) {
            bitmap += Grant.SIZE + 1 + hops.get(0).signature().length;
        }
        bytes[bitmap] ^= 0x01;
        return Bytes.of(bytes);
    }

    static List<Step> parse(List<String> lines) {
        List<Step> steps = new ArrayList<>();
        lines.forEach(line -> steps.add(Step.parse(line)));
        return steps;
    }
}
