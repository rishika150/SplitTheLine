package splittheline.verification.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import splittheline.core.scanner.Outcome;

/**
 * Predicts what every device should answer, from the written rules alone. It works on whole tickets
 * in ordinary sets, with no messages, bitmaps, signatures or storage, and calls nothing in the
 * engine. Only the names of the outcomes are shared.
 */
final class ReferenceModel {
    enum Status { NONE, LIVE, GIVEN_UP }

    record RequestName(int group, int source, int recipient) {}

    record GrantName(int group, int hop) {}

    /** What a grant says: who gives, who receives, everyone who has held it, and what is used. */
    record GrantFacts(int source, int recipient, List<Integer> holders, Set<Integer> used) {}

    static final class DeviceFacts {
        boolean started;
        boolean closed;
        final Map<Integer, Status> status = new HashMap<>();
        final Map<Integer, Set<Integer>> used = new HashMap<>();
        final Map<Integer, GrantName> received = new HashMap<>();
        final Map<Integer, GrantName> given = new HashMap<>();
        final Set<Integer> confirmed = new HashSet<>();
        final List<Integer> admitted = new ArrayList<>();

        Status status(int group) {
            return status.getOrDefault(group, Status.NONE);
        }
    }

    final Setting setting;
    final Map<Integer, DeviceFacts> devices = new HashMap<>();
    final Set<RequestName> requests = new HashSet<>();
    final Map<GrantName, GrantFacts> grants = new HashMap<>();
    final Set<GrantName> imported = new HashSet<>();

    ReferenceModel(Setting setting) {
        this.setting = setting;
        for (int id = 1; id <= setting.devices(); id++) {
            devices.put(id, new DeviceFacts());
        }
        for (int group = 0; group < setting.groups(); group++) {
            DeviceFacts owner = devices.get(setting.ownerOf(group));
            owner.status.put(group, Status.LIVE);
            owner.used.put(group, new TreeSet<>());
        }
    }

    /** Predicts the outcome and takes the effect into account. Null for a restart. */
    Outcome apply(Step step) {
        if (!reachesStorage(step)) {
            return decide(step, false);
        }
        return switch (step.fault()) {
            case NONE -> decide(step, true);
            case LOST -> Outcome.STORAGE_FAILURE;
            case BAD_SIGNATURE -> withBadSignature(step);
            case LOST_UNKNOWN -> step.op() == Step.Op.ADMIT
                    ? unknownAdmission(step) : decide(step, true);
            case COMMITTED_UNKNOWN -> {
                decide(step, true);
                yield step.op() == Step.Op.ADMIT ? unknownAdmission(step) : decide(step, true);
            }
        };
    }

    private Outcome unknownAdmission(Step step) {
        return devices.get(step.device()).admitted.contains(step.first())
                ? Outcome.OUTCOME_UNCERTAIN : Outcome.STORAGE_FAILURE;
    }

    /** Only commands that were going to sign something new can fail to. */
    private Outcome withBadSignature(Step step) {
        Outcome wanted = decide(step, false);
        return switch (wanted) {
            case REQUESTED, EXPORTED, IMPORTED, CLOSED -> Outcome.SIGNING_FAILED;
            default -> decide(step, true);
        };
    }

    /** Messages that are refused on sight never get as far as the database. */
    private boolean reachesStorage(Step step) {
        return switch (step.op()) {
            case ADMIT_FORGED, ADMIT_FOREIGN, IMPORT_DAMAGED, RESTART -> false;
            case EXPORT -> step.second() == step.device();
            case IMPORT -> grants.get(new GrantName(step.first(), step.second()))
                    .recipient() == step.device();
            default -> true;
        };
    }

    private Outcome decide(Step step, boolean commit) {
        DeviceFacts device = devices.get(step.device());
        return switch (step.op()) {
            case ADMIT -> admit(device, step, commit);
            case ADMIT_FORGED -> Outcome.INVALID_TICKET;
            case ADMIT_FOREIGN -> Outcome.WRONG_EVENT;
            case REQUEST -> request(device, step, commit);
            case EXPORT -> export(device, step, commit);
            case IMPORT -> receive(device, step, commit);
            case IMPORT_DAMAGED -> Outcome.INVALID_MESSAGE;
            case ACKNOWLEDGE -> acknowledge(device, step, commit);
            case START -> start(device, commit);
            case ENROLL_AGAIN -> Outcome.ALREADY_ENROLLED;
            case RESTART -> null;
            case CLOSE -> close(step.device(), device, commit);
        };
    }

    private Outcome start(DeviceFacts device, boolean commit) {
        if (device.closed) {
            return Outcome.EVENT_CLOSED;
        }
        if (device.started) {
            return Outcome.ALREADY_OPEN;
        }
        device.started = commit;
        return Outcome.OPENED;
    }

    private Outcome admit(DeviceFacts device, Step step, boolean commit) {
        int ticket = step.first();
        int group = setting.groupOf(ticket);
        if (!isOpen(device)) {
            return notOpen(device);
        }
        if (device.status(group) == Status.NONE) {
            boolean asked = requests.stream().anyMatch(request ->
                    request.group() == group && request.recipient() == step.device());
            return asked ? Outcome.TRANSFER_PENDING : Outcome.WRONG_GROUP;
        }
        if (device.used.get(group).contains(ticket)) {
            return Outcome.ALREADY_ADMITTED;
        }
        if (device.status(group) == Status.GIVEN_UP) {
            return givenUp(device, group);
        }
        if (commit) {
            device.used.get(group).add(ticket);
            device.admitted.add(ticket);
        }
        return Outcome.ADMITTED;
    }

    private Outcome request(DeviceFacts device, Step step, boolean commit) {
        int group = step.first();
        int source = step.second();
        if (!isOpen(device)) {
            return notOpen(device);
        }
        if (device.status(group) != Status.NONE) {
            return Outcome.PRIOR_HOLDER;
        }
        RequestName name = new RequestName(group, source, step.device());
        if (requests.contains(name)) {
            return Outcome.ALREADY_REQUESTED;
        }
        boolean couldHold = setting.isSpare(source) || setting.ownerOf(group) == source;
        if (!setting.isSpare(step.device()) || source == step.device() || !couldHold) {
            return Outcome.NOT_ELIGIBLE;
        }
        if (commit) {
            requests.add(name);
        }
        return Outcome.REQUESTED;
    }

    private Outcome export(DeviceFacts device, Step step, boolean commit) {
        int group = step.first();
        int recipient = step.third();
        if (step.second() != step.device()) {
            return Outcome.NOT_FOR_THIS_DEVICE;
        }
        GrantName given = device.given.get(group);
        if (given != null && grants.get(given).recipient() == recipient) {
            return Outcome.ALREADY_EXPORTED;
        }
        if (!isOpen(device)) {
            return notOpen(device);
        }
        if (device.status(group) == Status.NONE) {
            return Outcome.NOT_HOLDER;
        }
        if (device.status(group) == Status.GIVEN_UP) {
            return givenUp(device, group);
        }
        GrantName received = device.received.get(group);
        List<Integer> holders = received == null
                ? List.of(step.device()) : grants.get(received).holders();
        if (holders.contains(recipient)) {
            return Outcome.PRIOR_HOLDER;
        }
        int hop = received == null ? 1 : received.hop() + 1;
        if (hop > setting.maxTransfers()) {
            return Outcome.TRANSFER_LIMIT_REACHED;
        }
        if (commit) {
            List<Integer> next = new ArrayList<>(holders);
            next.add(recipient);
            GrantName name = new GrantName(group, hop);
            grants.put(name, new GrantFacts(
                    step.device(), recipient, next, new TreeSet<>(device.used.get(group))));
            device.given.put(group, name);
            device.status.put(group, Status.GIVEN_UP);
        }
        return Outcome.EXPORTED;
    }

    private Outcome receive(DeviceFacts device, Step step, boolean commit) {
        int group = step.first();
        GrantName name = new GrantName(group, step.second());
        GrantFacts grant = grants.get(name);
        if (grant.recipient() != step.device()) {
            return Outcome.NOT_FOR_THIS_DEVICE;
        }
        if (name.equals(device.received.get(group))) {
            return Outcome.ALREADY_IMPORTED;
        }
        if (!isOpen(device)) {
            return notOpen(device);
        }
        if (commit) {
            device.received.put(group, name);
            device.status.put(group, Status.LIVE);
            device.used.put(group, new TreeSet<>(grant.used()));
            imported.add(name);
        }
        return Outcome.IMPORTED;
    }

    private Outcome acknowledge(DeviceFacts device, Step step, boolean commit) {
        int group = step.first();
        if (!new GrantName(group, step.second()).equals(device.given.get(group))) {
            return Outcome.UNKNOWN_GRANT;
        }
        if (device.confirmed.contains(group)) {
            return Outcome.ALREADY_ACKNOWLEDGED;
        }
        if (!isOpen(device)) {
            return notOpen(device);
        }
        if (commit) {
            device.confirmed.add(group);
        }
        return Outcome.ACKNOWLEDGED;
    }

    private Outcome close(int id, DeviceFacts device, boolean commit) {
        if (device.closed) {
            return Outcome.ALREADY_CLOSED;
        }
        if (requests.stream().anyMatch(request -> request.recipient() == id
                && device.status(request.group()) == Status.NONE)) {
            return Outcome.REQUEST_OUTSTANDING;
        }
        device.closed = commit;
        return Outcome.CLOSED;
    }

    private static Outcome givenUp(DeviceFacts device, int group) {
        return device.confirmed.contains(group)
                ? Outcome.AUTHORITY_TRANSFERRED : Outcome.TRANSFER_PENDING;
    }

    static boolean isOpen(DeviceFacts device) {
        return device.started && !device.closed;
    }

    private static Outcome notOpen(DeviceFacts device) {
        return device.closed ? Outcome.EVENT_CLOSED : Outcome.EVENT_NOT_OPEN;
    }

}
