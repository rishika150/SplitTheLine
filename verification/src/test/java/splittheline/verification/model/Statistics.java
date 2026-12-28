package splittheline.verification.model;

import java.util.Map;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.stream.Collectors;

/** Counts what really happened, so that a run can be judged by more than its size. */
final class Statistics {
    private final Map<String, LongAdder> counters = new ConcurrentSkipListMap<>();

    void count(String name) {
        add(name, 1);
    }

    void add(String name, long amount) {
        counters.computeIfAbsent(name, key -> new LongAdder()).add(amount);
    }

    long get(String name) {
        LongAdder counter = counters.get(name);
        return counter == null ? 0 : counter.sum();
    }

    long total(String prefix) {
        return counters.entrySet().stream().filter(entry -> entry.getKey().startsWith(prefix))
                .mapToLong(entry -> entry.getValue().sum()).sum();
    }

    @Override
    public String toString() {
        return counters.entrySet().stream()
                .map(entry -> String.format("%-52s %,10d", entry.getKey(), entry.getValue().sum()))
                .collect(Collectors.joining(System.lineSeparator()));
    }
}
