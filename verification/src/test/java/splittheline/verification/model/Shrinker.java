package splittheline.verification.model;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/** Leaves out as many steps as it can while a sequence still fails. */
final class Shrinker {
    private Shrinker() {}

    static List<Step> shrink(List<Step> failing, Predicate<List<Step>> fails) {
        List<Step> current = failing;
        int size = Math.max(1, current.size() / 2);
        while (true) {
            boolean shorter = false;
            for (int from = 0; from < current.size(); ) {
                List<Step> candidate = new ArrayList<>(current);
                candidate.subList(from, Math.min(from + size, current.size())).clear();
                if (fails.test(candidate)) {
                    current = candidate;
                    shorter = true;
                } else {
                    from += size;
                }
            }
            if (size == 1 && !shorter) {
                return current;
            }
            size = Math.max(1, size / 2);
        }
    }
}
