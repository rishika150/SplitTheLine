package splittheline.verification.model;

import java.util.Random;

/** The size of one generated event. Scanners are numbered from 1, then the spares. */
record Setting(int tickets, int scanners, int spares, int maxTransfers) {
    static final int GROUP_SIZE = 125;
    static final int MAX_DEVICES = 20;

    static Setting random(Random random) {
        int devices = 3 + random.nextInt(MAX_DEVICES - 2);
        int spares = Math.min(devices - 1, 2 + random.nextInt(5));
        int groups = 1 + random.nextInt(10);
        int inLastGroup = random.nextInt(4) == 0 ? GROUP_SIZE : 1 + random.nextInt(GROUP_SIZE);
        int maxTransfers = random.nextInt(8) == 0 ? 1 : 2;
        return new Setting(
                (groups - 1) * GROUP_SIZE + inLastGroup, devices - spares, spares, maxTransfers);
    }

    int devices() {
        return scanners + spares;
    }

    int groups() {
        return (tickets + GROUP_SIZE - 1) / GROUP_SIZE;
    }

    int groupOf(int ticket) {
        return (ticket - 1) / GROUP_SIZE;
    }

    int firstTicket(int group) {
        return group * GROUP_SIZE + 1;
    }

    int size(int group) {
        return Math.min(GROUP_SIZE, tickets - group * GROUP_SIZE);
    }

    int ownerOf(int group) {
        return group * scanners / groups() + 1;
    }

    boolean isSpare(int device) {
        return device > scanners;
    }
}
