package splittheline.reconciliation;

import java.util.List;
import splittheline.core.FinalHead;
import splittheline.core.JournalEntry;

/**
 * What has arrived from one phone, whether it fits together or not.
 *
 * @param entries intact entries of its journal in any order. There may be different ones with the same
 *     sequence.
 * @param finalHeads every end of its journal that it has signed. An honest phone signs one.
 */
public record DeviceEvidence(List<JournalEntry> entries, List<FinalHead> finalHeads) {
    public static final DeviceEvidence NONE = new DeviceEvidence(List.of(), List.of());

    public DeviceEvidence {
        entries = List.copyOf(entries);
        finalHeads = List.copyOf(finalHeads);
    }
}
