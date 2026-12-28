package splittheline.core.scanner;

import splittheline.core.UsedBitmap;

/**
 * A group that this device holds or has held.
 *
 * @param live whether this device may admit the group's tickets. Once false it stays false.
 * @param version changes with every update, so that a write based on an older state is refused
 */
public record Holding(long group, boolean live, UsedBitmap used, long version) {

    static Holding received(long group, UsedBitmap used) {
        return new Holding(group, true, used, 1);
    }

    Holding admit(int position) {
        requireLive();
        return new Holding(group, true, used.with(position), version + 1);
    }

    /** Gives the group up. There is no way back. */
    Holding relinquish() {
        requireLive();
        return new Holding(group, false, used, version + 1);
    }

    private void requireLive() {
        if (!live) {
            throw new IllegalStateException("group " + group + " was given up");
        }
    }
}
