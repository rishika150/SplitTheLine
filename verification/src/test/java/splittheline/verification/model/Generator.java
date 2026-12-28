package splittheline.verification.model;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import splittheline.verification.model.ReferenceModel.DeviceFacts;
import splittheline.verification.model.ReferenceModel.GrantName;
import splittheline.verification.model.ReferenceModel.RequestName;
import splittheline.verification.model.ReferenceModel.Status;
import splittheline.verification.model.Step.Fault;
import splittheline.verification.model.Step.Op;

/**
 * Makes up a sequence from a seed. It follows the model, so that most steps move something forward
 * and the rest are the repeats, detours and failures that an evening would bring.
 */
final class Generator {
    /** Most scans use a few neighbouring tickets, so that copies meet often. */
    private static final int POPULAR = 12;

    private final Random random;
    private final ReferenceModel model;
    private final Setting setting;

    private Generator(Setting setting, Random random) {
        this.random = random;
        this.model = new ReferenceModel(setting);
        this.setting = setting;
    }

    record Sequence(Setting setting, List<Step> steps) {}

    static Sequence sequence(long seed, int length) {
        // Neighbouring seeds would otherwise start out alike.
        Random random = new Random(seed * 0x9E3779B97F4A7C15L);
        Generator generator = new Generator(Setting.random(random), random);
        List<Step> steps = new ArrayList<>();
        // Devices normally start before the doors open. That is not part of the counted sequence.
        for (int device : generator.model.devices.keySet()) {
            if (random.nextInt(25) != 0) {
                Step start = Step.of(Op.START, device);
                generator.model.apply(start);
                steps.add(start);
            }
        }
        for (int i = 0; i < length; i++) {
            Step step = generator.withFault(generator.next());
            generator.model.apply(step);
            steps.add(step);
        }
        return new Sequence(generator.setting, steps);
    }

    private Step withFault(Step step) {
        if (random.nextInt(20) != 0 || step.op() == Op.RESTART) {
            return step;
        }
        Fault[] faults = Fault.values();
        return step.with(faults[1 + random.nextInt(faults.length - 1)]);
    }

    private Step next() {
        for (int attempt = 0; attempt < 20; attempt++) {
            Step step = propose(random.nextInt(100));
            if (step != null) {
                return step;
            }
        }
        return Step.of(Op.ADMIT, anyDevice(), anyTicket());
    }

    /** Null if there is nothing of that kind to do at the moment. */
    private Step propose(int choice) {
        if (choice < 28) {
            return freshAdmission();
        } else if (choice < 33) {
            return repeatedAdmission();
        } else if (choice < 38) {
            return random.nextInt(3) == 0
                    ? Step.of(Op.ADMIT, anyDevice(), anyTicket()) : scanAtFormerHolder();
        } else if (choice < 50) {
            return usefulRequest();
        } else if (choice < 61) {
            return usefulExport();
        } else if (choice < 72) {
            return usefulImport();
        } else if (choice < 79) {
            return usefulReceipt();
        } else if (choice < 83) {
            GrantName name = pick(sortedGrants(model.imported));
            return name == null ? null : deliver(Op.IMPORT, recipient(name), name);
        } else if (choice < 86) {
            return repeatedRequestOrExport();
        } else if (choice < 88) {
            GrantName name = pick(sortedGrants(model.imported));
            return name == null ? null
                    : deliver(Op.ACKNOWLEDGE, model.grants.get(name).source(), name);
        } else if (choice < 91) {
            return misdirected();
        } else if (choice < 95) {
            return Step.of(Op.RESTART, busyDevice());
        } else if (choice < 97) {
            return damaged();
        } else if (choice < 99) {
            return Step.of(random.nextBoolean() ? Op.ENROLL_AGAIN : Op.START, anyDevice());
        }
        return Step.of(Op.CLOSE, anyDevice());
    }

    private Step freshAdmission() {
        List<Step> scans = new ArrayList<>();
        for (Map.Entry<Integer, DeviceFacts> entry : model.devices.entrySet()) {
            DeviceFacts device = entry.getValue();
            for (int group : device.status.keySet()) {
                if (ReferenceModel.isOpen(device) && device.status(group) == Status.LIVE) {
                    int ticket = ticketOf(group);
                    if (!device.used.get(group).contains(ticket)) {
                        // Received groups are where the interesting history is.
                        int weight = device.received.containsKey(group) ? 4 : 1;
                        for (int i = 0; i < weight; i++) {
                            scans.add(Step.of(Op.ADMIT, entry.getKey(), ticket));
                        }
                    }
                }
            }
        }
        return pick(scans);
    }

    private Step repeatedAdmission() {
        List<Integer> used = new ArrayList<>();
        model.devices.values().forEach(device -> used.addAll(device.admitted));
        Integer ticket = pick(used);
        if (ticket == null) {
            return null;
        }
        Integer holder = holderOf(setting.groupOf(ticket));
        boolean elsewhere = holder == null || random.nextInt(3) == 0;
        return Step.of(Op.ADMIT, elsewhere ? anyDevice() : holder, ticket);
    }

    /** The moment that matters most: the group is gone, and the device must know it. */
    private Step scanAtFormerHolder() {
        List<Step> scans = new ArrayList<>();
        model.devices.forEach((id, device) -> device.given.keySet().forEach(
                group -> scans.add(Step.of(Op.ADMIT, id, ticketOf(group)))));
        return pick(scans);
    }

    private Step usefulRequest() {
        List<Step> requests = new ArrayList<>();
        for (int group = 0; group < setting.groups(); group++) {
            Integer holder = holderOf(group);
            if (holder == null) {
                continue;
            }
            GrantName received = model.devices.get(holder).received.get(group);
            if (received != null && received.hop() >= setting.maxTransfers()) {
                continue;
            }
            for (int spare = setting.scanners() + 1; spare <= setting.devices(); spare++) {
                DeviceFacts device = model.devices.get(spare);
                if (ReferenceModel.isOpen(device) && device.status(group) == Status.NONE
                        && !model.requests.contains(new RequestName(group, holder, spare))) {
                    requests.add(Step.of(Op.REQUEST, spare, group, holder));
                }
            }
        }
        return pick(requests);
    }

    private Step usefulExport() {
        List<Step> exports = new ArrayList<>();
        for (RequestName request : model.requests) {
            DeviceFacts source = model.devices.get(request.source());
            if (ReferenceModel.isOpen(source) && source.status(request.group()) == Status.LIVE) {
                exports.add(export(request));
            }
        }
        return pick(sorted(exports));
    }

    private Step usefulImport() {
        List<Step> imports = new ArrayList<>();
        for (GrantName name : model.grants.keySet()) {
            if (!model.imported.contains(name)) {
                imports.add(deliver(Op.IMPORT, recipient(name), name));
            }
        }
        return pick(sorted(imports));
    }

    private Step usefulReceipt() {
        List<Step> receipts = new ArrayList<>();
        for (GrantName name : model.imported) {
            int source = model.grants.get(name).source();
            if (!model.devices.get(source).confirmed.contains(name.group())) {
                receipts.add(deliver(Op.ACKNOWLEDGE, source, name));
            }
        }
        return pick(sorted(receipts));
    }

    private Step repeatedRequestOrExport() {
        RequestName request = pick(sortedRequests());
        if (request == null) {
            return null;
        }
        return random.nextInt(3) == 0
                ? Step.of(Op.REQUEST, request.recipient(), request.group(), request.source())
                : export(request);
    }

    /** A real message shown to a device that it is not meant for, or a pointless request. */
    private Step misdirected() {
        int choice = random.nextInt(4);
        GrantName name = pick(sortedGrants(choice == 0
                ? model.grants.keySet() : model.imported));
        if (choice < 2 && name != null) {
            return deliver(choice == 0 ? Op.IMPORT : Op.ACKNOWLEDGE, anyDevice(), name);
        }
        RequestName request = pick(sortedRequests());
        if (choice == 2 && request != null) {
            return Step.of(Op.EXPORT, anyDevice(),
                    request.group(), request.source(), request.recipient());
        }
        return Step.of(Op.REQUEST, anyDevice(), random.nextInt(setting.groups()), anyDevice());
    }

    private Step damaged() {
        GrantName name = pick(sortedGrants(model.grants.keySet()));
        return switch (random.nextInt(3)) {
            case 0 -> Step.of(Op.ADMIT_FORGED, busyDevice(), anyTicket());
            case 1 -> Step.of(Op.ADMIT_FOREIGN, busyDevice(), anyTicket());
            default -> name == null ? null : deliver(Op.IMPORT_DAMAGED, recipient(name), name);
        };
    }

    private static Step export(RequestName request) {
        return Step.of(Op.EXPORT, request.source(),
                request.group(), request.source(), request.recipient());
    }

    private static Step deliver(Op op, int device, GrantName name) {
        return Step.of(op, device, name.group(), name.hop());
    }

    private int recipient(GrantName name) {
        return model.grants.get(name).recipient();
    }

    private Integer holderOf(int group) {
        for (Map.Entry<Integer, DeviceFacts> entry : model.devices.entrySet()) {
            if (entry.getValue().status(group) == Status.LIVE) {
                return entry.getKey();
            }
        }
        return null;
    }

    private int anyDevice() {
        return 1 + random.nextInt(setting.devices());
    }

    /** A device with some history if there is one. */
    private int busyDevice() {
        List<Integer> busy = new ArrayList<>();
        model.devices.forEach((id, device) -> {
            if (!device.admitted.isEmpty() || !device.received.isEmpty()
                    || !device.given.isEmpty()) {
                busy.add(id);
            }
        });
        Integer device = pick(busy);
        return device == null ? anyDevice() : device;
    }

    private int anyTicket() {
        return ticketOf(random.nextInt(setting.groups()));
    }

    private int ticketOf(int group) {
        int size = setting.size(group);
        int position = random.nextInt(5) == 0
                ? random.nextInt(size) : random.nextInt(Math.min(POPULAR, size));
        return setting.firstTicket(group) + position;
    }

    private List<RequestName> sortedRequests() {
        List<RequestName> requests = new ArrayList<>(model.requests);
        requests.sort(Comparator.comparing(RequestName::toString));
        return requests;
    }

    private static List<GrantName> sortedGrants(Set<GrantName> names) {
        List<GrantName> grants = new ArrayList<>(names);
        grants.sort(Comparator.comparing(GrantName::toString));
        return grants;
    }

    /** Hash order is not promised to be the same everywhere, and a seed has to be. */
    private static List<Step> sorted(List<Step> steps) {
        steps.sort(Comparator.comparing(Step::toString));
        return steps;
    }

    private <T> T pick(List<T> choices) {
        return choices.isEmpty() ? null : choices.get(random.nextInt(choices.size()));
    }
}
