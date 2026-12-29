package splittheline.reconciliation;

import java.util.List;
import java.util.OptionalInt;
import java.util.OptionalLong;
import splittheline.core.Bytes;

/**
 * What the evidence amounts to.
 *
 * @param incidents contradictions first, then what is missing
 */
public record Report(
        Status status, List<Device> devices, List<Lane> lanes, Totals totals,
        List<Incident> incidents) {

    public Report {
        devices = List.copyOf(devices);
        lanes = List.copyOf(lanes);
        incidents = List.copyOf(incidents);
    }

    public enum Status {
        /** Every phone has closed and handed in everything, every lane is finished, nothing conflicts. */
        RECONCILED,
        /** Something is missing. What is there does not conflict. */
        INCOMPLETE,
        /** Records conflict. There may be something missing as well. */
        CONTRADICTORY
    }

    public enum Journal {
        /** Nothing has arrived. */
        NONE,
        /** Complete up to some entry, and not closed. */
        OPEN,
        /** Entries are missing in between or before a signed end. */
        GAPS,
        /** Unbroken from the first entry to the signed end. */
        COMPLETE,
        CONFLICTING
    }

    /**
     * @param unbrokenTo last sequence up to which nothing is missing
     * @param missing first and last sequence of each gap
     * @param signedEnd sequence at which the phone says that its journal ends
     * @param admissions tickets that this phone says it let in
     * @param waitingFor lanes that it asked for and did not get
     */
    public record Device(
            int id, Journal journal, long unbrokenTo, List<Range> missing, OptionalLong signedEnd,
            int admissions, List<Long> waitingFor) {
        public Device {
            missing = List.copyOf(missing);
            waitingFor = List.copyOf(waitingFor);
        }
    }

    public record Range(long first, long last) {}

    public enum LaneState {
        /** Its last holder has closed with it, and everything up to there is known. */
        FINISHED,
        /** The last known holder has not closed, or not everything from it is here. */
        HOLDER_OPEN,
        /** Given away, and nothing shows that it arrived. */
        IN_TRANSIT,
        /** It was given to two phones, or the journal of its holder is in conflict. */
        CONFLICTING
    }

    /**
     * @param holder the last phone that is known to have had it
     * @param admitted different tickets that somebody says were let in
     * @param usedAtHandover tickets that were used at the last handover, if there was one
     */
    public record Lane(
            long index, LaneState state, int holder, int admitted, OptionalInt usedAtHandover,
            List<Transfer> transfers) {
        public Lane {
            transfers = List.copyOf(transfers);
        }
    }

    /**
     * @param released the source has it in its journal
     * @param received the recipient has it in its journal, or has signed a receipt for it
     * @param confirmed the source has that receipt
     */
    public record Transfer(
            Bytes grant, int hop, int from, int to, int used, boolean released, boolean received,
            boolean confirmed) {}

    /**
     * @param admitted different tickets
     * @param admittedAgain admissions beyond the first one of each ticket
     * @param unexplained tickets that a handover says were used, and that no journal here has admitted
     */
    public record Totals(long tickets, int admitted, int admittedAgain, int unexplained) {}
}
