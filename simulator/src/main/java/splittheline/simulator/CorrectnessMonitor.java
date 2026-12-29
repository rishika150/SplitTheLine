package splittheline.simulator;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Watches from outside whether the scanners keep the rules. It is given what was observed, keeps a
 * ledger of its own, and knows nothing about how the engine decides. No scanner can ask it anything.
 *
 * <p>A scanner that cannot be observed still counts with its last known state. Being unreachable is
 * not the same as having given a group up.
 */
final class CorrectnessMonitor {
    enum Status {
        /** True of everything that has been observed so far. */
        VERIFIED,
        /** Nothing contradicts it, but a scanner that matters cannot be observed. */
        INSUFFICIENT_EVIDENCE,
        VIOLATED
    }

    enum Rule {
        AT_MOST_ONE_HOLDER,
        ONE_ADMISSION_PER_TICKET,
        USED_TICKETS_STAY_USED,
        FORMER_HOLDERS_STAY_LOCKED,
        OTHER_GROUPS_UNAFFECTED,
        TRANSFERS_STAY_BOUNDED,
        REPEATS_CHANGE_NOTHING
    }

    /** What one scanner's own record says about a group. */
    record GroupState(boolean active, boolean givenUp, Set<Long> used) {
        GroupState {
            used = Set.copyOf(used);
        }
    }

    /**
     * @param observable whether this is its state now, and not the last one before it went away
     * @param recorded tickets with an admission in its journal
     */
    record ScannerState(boolean observable, Map<String, GroupState> groups, Set<Long> recorded) {
        ScannerState {
            groups = Map.copyOf(groups);
            recorded = Set.copyOf(recorded);
        }
    }

    /** Somebody was let in. */
    record Entry(String scanner, String group, long ticket) {}

    /**
     * What there was to see after one operation.
     *
     * @param group the only group that the operation was about, or null
     * @param entry the admission that it showed, or null
     * @param repeatReader the scanner that read a message which it had read before, or null
     * @param paths for each group that has moved, its holders in order
     */
    record Observation(
            int step, String group, Entry entry, String repeatReader,
            Map<String, ScannerState> scanners, Map<String, List<String>> paths) {}

    /** @param step when it was first violated, or null */
    record Finding(Rule rule, Status status, String detail, Integer step) {}

    record Report(Status status, List<Finding> findings) {
        Report {
            findings = List.copyOf(findings);
        }
    }

    private final int maxTransfers;
    private final Map<String, String> firstOwners;
    /** The reference ledger: every ticket that was let in, by group. */
    private final Map<String, Set<Long>> letIn = new HashMap<>();
    private final Map<Rule, Finding> violations = new EnumMap<>(Rule.class);
    private Map<String, ScannerState> previous = Map.of();

    CorrectnessMonitor(int maxTransfers, Map<String, String> firstOwners) {
        this.maxTransfers = maxTransfers;
        this.firstOwners = Map.copyOf(firstOwners);
    }

    Report observe(Observation now) {
        checkEntry(now);
        checkHolders(now);
        checkRecords(now);
        for (Map.Entry<String, ScannerState> scanner : now.scanners().entrySet()) {
            ScannerState before = previous.get(scanner.getKey());
            if (before != null) {
                checkProgress(now, scanner.getKey(), before, scanner.getValue());
            }
        }
        checkPaths(now);
        previous = Map.copyOf(now.scanners());
        return report(now);
    }

    private void checkEntry(Observation now) {
        Entry entry = now.entry();
        if (entry == null) {
            return;
        }
        require(letIn.computeIfAbsent(entry.group(), group -> new HashSet<>()).add(entry.ticket()),
                now, Rule.ONE_ADMISSION_PER_TICKET,
                "ticket " + entry.ticket() + " was admitted twice");
        GroupState before = groupIn(previous.get(entry.scanner()), entry.group());
        require(before != null && before.active(), now, Rule.FORMER_HOLDERS_STAY_LOCKED,
                entry.scanner() + " admitted ticket " + entry.ticket() + " without holding "
                        + entry.group());
    }

    private void checkHolders(Observation now) {
        for (String group : firstOwners.keySet()) {
            List<String> holders = holders(now, group);
            require(holders.size() <= 1, now, Rule.AT_MOST_ONE_HOLDER,
                    group + " is held by " + String.join(" and ", holders));
            for (String holder : holders) {
                Set<Long> used = now.scanners().get(holder).groups().get(group).used();
                require(used.containsAll(letIn.getOrDefault(group, Set.of())), now,
                        Rule.USED_TICKETS_STAY_USED,
                        holder + " holds " + group + " without knowing every ticket used in it");
            }
        }
    }

    /** The journals together may not hold a ticket twice, even if nobody was seen going in. */
    private void checkRecords(Observation now) {
        Set<Long> all = new HashSet<>();
        for (String scanner : new TreeSet<>(now.scanners().keySet())) {
            for (long ticket : now.scanners().get(scanner).recorded()) {
                require(all.add(ticket), now, Rule.ONE_ADMISSION_PER_TICKET,
                        "ticket " + ticket + " is recorded by two scanners");
            }
        }
        Entry entry = now.entry();
        require(entry == null || now.scanners().get(entry.scanner()).recorded()
                        .contains(entry.ticket()),
                now, Rule.ONE_ADMISSION_PER_TICKET,
                "an admission was shown and not recorded");
    }

    private void checkProgress(
            Observation now, String scanner, ScannerState before, ScannerState after) {
        for (Map.Entry<String, GroupState> old : before.groups().entrySet()) {
            String group = old.getKey();
            GroupState current = after.groups().get(group);
            require(current != null && current.used().containsAll(old.getValue().used()), now,
                    Rule.USED_TICKETS_STAY_USED, scanner + " forgot used tickets of " + group);
            require(current == null || !old.getValue().givenUp() || !current.active(), now,
                    Rule.FORMER_HOLDERS_STAY_LOCKED, scanner + " took " + group + " back");
        }
        Set<String> all = new TreeSet<>(before.groups().keySet());
        all.addAll(after.groups().keySet());
        for (String group : all) {
            boolean same = Objects.equals(before.groups().get(group), after.groups().get(group));
            require(same || group.equals(now.group()), now, Rule.OTHER_GROUPS_UNAFFECTED,
                    group + " changed at " + scanner + " without being concerned");
            require(same || !scanner.equals(now.repeatReader()), now, Rule.REPEATS_CHANGE_NOTHING,
                    "a repeated message changed " + group + " at " + scanner);
        }
    }

    private void checkPaths(Observation now) {
        for (Map.Entry<String, List<String>> path : now.paths().entrySet()) {
            List<String> holders = path.getValue();
            require(holders.size() - 1 <= maxTransfers
                            && new HashSet<>(holders).size() == holders.size()
                            && holders.get(0).equals(firstOwners.get(path.getKey())),
                    now, Rule.TRANSFERS_STAY_BOUNDED,
                    path.getKey() + " went " + String.join(" to ", holders));
        }
    }

    private Report report(Observation now) {
        List<String> unseen = new ArrayList<>();
        for (String group : new TreeSet<>(firstOwners.keySet())) {
            for (String holder : holders(now, group)) {
                if (!now.scanners().get(holder).observable()) {
                    unseen.add(holder + " last held " + group);
                }
            }
        }
        List<Finding> findings = new ArrayList<>();
        Status overall = Status.VERIFIED;
        for (Rule rule : Rule.values()) {
            Finding finding = violations.get(rule);
            if (finding == null) {
                boolean blind = !unseen.isEmpty() && dependsOnHolder(rule);
                finding = blind
                        ? new Finding(rule, Status.INSUFFICIENT_EVIDENCE,
                                String.join(", ", unseen) + ", and cannot be observed", null)
                        : new Finding(rule, Status.VERIFIED, null, null);
            }
            findings.add(finding);
            if (finding.status().compareTo(overall) > 0) {
                overall = finding.status();
            }
        }
        return new Report(overall, findings);
    }

    private static boolean dependsOnHolder(Rule rule) {
        return rule == Rule.AT_MOST_ONE_HOLDER || rule == Rule.ONE_ADMISSION_PER_TICKET
                || rule == Rule.USED_TICKETS_STAY_USED;
    }

    private static List<String> holders(Observation now, String group) {
        List<String> holders = new ArrayList<>();
        for (String scanner : new TreeSet<>(now.scanners().keySet())) {
            GroupState state = groupIn(now.scanners().get(scanner), group);
            if (state != null && state.active()) {
                holders.add(scanner);
            }
        }
        return holders;
    }

    private static GroupState groupIn(ScannerState scanner, String group) {
        return scanner == null ? null : scanner.groups().get(group);
    }

    /** The first violation of a rule is kept. Nothing that happens later makes it undone. */
    private void require(boolean condition, Observation now, Rule rule, String detail) {
        if (!condition) {
            violations.putIfAbsent(
                    rule, new Finding(rule, Status.VIOLATED, detail, now.step()));
        }
    }
}
