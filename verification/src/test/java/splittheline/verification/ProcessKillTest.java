package splittheline.verification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static splittheline.core.Venue.A;
import static splittheline.core.Venue.BLUE_02;
import static splittheline.core.Venue.E;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import splittheline.core.Bytes;
import splittheline.core.JournalEntry;
import splittheline.core.Venue;
import splittheline.core.scanner.Command;
import splittheline.core.scanner.Decision;
import splittheline.core.scanner.LocalSnapshot;
import splittheline.core.scanner.Outcome;
import splittheline.verification.InterruptedCommands.StopAt;

/**
 * Kills a real process on either side of a commit, for every kind of command. This is about the
 * process. It does not test what a disk keeps after losing power.
 */
class ProcessKillTest {
    private static final int KILLED_BY_SIGKILL = 128 + 9;

    @TempDir Path directory;

    private Phones phones;
    private Phone a;
    private Phone e;

    @BeforeEach
    void openVenue() throws Exception {
        phones = new Phones(Venue.northLawn(), directory);
        a = phones.get(A);
        e = phones.get(E);
    }

    @AfterEach
    void closeVenue() throws Exception {
        phones.close();
    }

    @Test
    void anInterruptedAdmission() throws Exception {
        LocalSnapshot recovered = interrupted(a, new Command.Admit(phones.venue.ticket(145)),
                Outcome.ADMITTED, Outcome.ALREADY_ADMITTED);

        // Nobody saw a green screen, so this is what a supervisor has to look at.
        assertEquals(145, recovered.lastAdmission().orElseThrow());
        assertEquals("Blue 02", phones.venue.manifest().groupOfTicket(145).label());
        List<JournalEntry> journal = a.journal();
        JournalEntry last = journal.get(journal.size() - 1);
        assertEquals(JournalEntry.Kind.ADMITTED, last.kind());
        assertEquals(Bytes.of(new byte[] {0, 0, 0, (byte) 145}), last.body());
        // Not here, not after more restarts, and not at whoever holds the group next.
        a.restart();
        assertEquals(Outcome.ALREADY_ADMITTED, a.admit(145).outcome());
        phones.handOver(BLUE_02, A, E);
        assertEquals(Outcome.ALREADY_ADMITTED, e.admit(145).outcome());
        assertEquals(Outcome.ALREADY_ADMITTED, a.admit(145).outcome());
    }

    @Test
    void anInterruptedRequest() throws Exception {
        LocalSnapshot recovered = interrupted(e, new Command.Request(BLUE_02, A),
                Outcome.REQUESTED, Outcome.ALREADY_REQUESTED);

        assertEquals(LocalSnapshot.Status.REQUESTED,
                recovered.group(BLUE_02).orElseThrow().status());
    }

    @Test
    void anInterruptedExport() throws Exception {
        a.expect(Outcome.ADMITTED, a.admit(145));
        Bytes request = e.expect(Outcome.REQUESTED, e.request(BLUE_02, A));

        LocalSnapshot recovered = interrupted(a, new Command.Export(request),
                Outcome.EXPORTED, Outcome.ALREADY_EXPORTED);

        assertEquals(LocalSnapshot.Status.SENT_UNCONFIRMED,
                recovered.group(BLUE_02).orElseThrow().status());
        assertEquals(Outcome.TRANSFER_PENDING, a.admit(146).outcome());
        e.expect(Outcome.IMPORTED,
                e.receive(recovered.group(BLUE_02).orElseThrow().messages().get(0).envelope()));
        assertEquals(Outcome.ALREADY_ADMITTED, e.admit(145).outcome());
        assertEquals(Outcome.ADMITTED, e.admit(146).outcome());
    }

    @Test
    void anInterruptedImport() throws Exception {
        Bytes grant = phones.export(BLUE_02, A, E);

        interrupted(e, new Command.Import(grant), Outcome.IMPORTED, Outcome.ALREADY_IMPORTED);

        assertEquals(Outcome.ADMITTED, e.admit(146).outcome());
    }

    @Test
    void anInterruptedReceipt() throws Exception {
        Bytes grant = phones.export(BLUE_02, A, E);
        Bytes receipt = e.expect(Outcome.IMPORTED, e.receive(grant));

        interrupted(a, new Command.Acknowledge(receipt),
                Outcome.ACKNOWLEDGED, Outcome.ALREADY_ACKNOWLEDGED);
    }

    @Test
    void anInterruptedClose() throws Exception {
        interrupted(a, new Command.Close(), Outcome.CLOSED, Outcome.ALREADY_CLOSED);
    }

    /**
     * Kills a child while it is admitting as fast as it can. Every admission it reported must be on
     * record, and at most the one it was working on may be there without having been reported.
     */
    @Test
    void aKillAtAnyMomentLosesNothingThatWasShown() throws Exception {
        int next = 1;
        int unreported = 0;
        List<Integer> shown = new ArrayList<>();
        for (int round = 0; round < 8; round++) {
            List<Command> scans = new ArrayList<>();
            for (int ticket = next; ticket < next + 30; ticket++) {
                scans.add(new Command.Admit(phones.venue.ticket(ticket)));
            }
            a.close();
            List<Long> reported = new ArrayList<>();
            try (Child child = new Child(a, StopAt.NOWHERE)) {
                scans.forEach(child::send);
                while (reported.size() < 1 + 3 * round) {
                    reported.add(child.readAdmission());
                }
                // Admitting takes about a millisecond, so this lands at different points of one.
                LockSupport.parkNanos(round * 300_000L);
                child.kill();
                // Whatever it managed to print before it died also counts as shown.
                for (Long more = child.readAdmission(); more != null; more = child.readAdmission()) {
                    reported.add(more);
                }
            }
            a.restart();

            int first = next;
            List<Long> recorded = a.store.read(tx -> tx.admissions()).stream()
                    .filter(ticket -> ticket >= first).toList();
            assertEquals(reported, recorded.subList(0, reported.size()));
            assertTrue(recorded.size() - reported.size() <= 1, recorded + " but " + reported);
            unreported += recorded.size() - reported.size();
            shown.add(reported.size());
            next += recorded.size();
        }
        System.out.println("evidence: killed after showing " + shown + " admissions, all kept, "
                + unreported + " more were recorded but not shown");
    }

    private LocalSnapshot interrupted(Phone phone, Command command, Outcome first, Outcome again)
            throws Exception {
        LocalSnapshot before = phone.snapshot();
        killAt(StopAt.BEFORE_COMMIT, phone, command);
        assertEquals(before, phone.snapshot(), "nothing may remain of an uncommitted command");

        killAt(StopAt.AFTER_COMMIT, phone, command);
        LocalSnapshot after = phone.snapshot();
        assertEquals(before.journalLength() + 1, after.journalLength());
        Decision repeated = phone.scanner.execute(command);
        assertEquals(again, repeated.outcome());
        assertEquals(after, phone.snapshot());
        System.out.println("evidence: " + first + " killed before commit left no trace, killed after"
                + " commit was recovered as " + again);
        return after;
    }

    private static void killAt(StopAt stopAt, Phone phone, Command command) throws Exception {
        phone.close();
        try (Child child = new Child(phone, stopAt)) {
            child.send(command);
            assertEquals(InterruptedCommands.BARRIER, child.readLine());
            child.kill();
        }
        phone.restart();
    }

    /** A JVM started by this test and always killed by it. */
    private static final class Child implements AutoCloseable {
        private static final long WAIT_SECONDS = 20;

        private final Process process;
        private final PrintStream input;
        private final BufferedReader output;

        Child(Phone phone, StopAt stopAt) throws Exception {
            process = new ProcessBuilder(
                    Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "--enable-native-access=ALL-UNNAMED",
                    // A killed JVM cannot delete its unpacked native library.
                    "-Dorg.sqlite.tmpdir=" + phone.file.getParent(),
                    "-cp", System.getProperty("java.class.path").replace(
                            File.pathSeparator + File.pathSeparator, File.pathSeparator),
                    InterruptedCommands.class.getName(), phone.file.toString(), stopAt.name())
                    .redirectError(ProcessBuilder.Redirect.INHERIT)
                    .start();
            input = new PrintStream(
                    process.getOutputStream(), true, StandardCharsets.US_ASCII);
            output = new BufferedReader(new InputStreamReader(
                    process.getInputStream(), StandardCharsets.US_ASCII));
            input.println(Base64.getEncoder().encodeToString(
                    Venue.privateKey(phone.id).getEncoded()));
            assertEquals(InterruptedCommands.READY, readLine());
        }

        void send(Command command) {
            input.println(InterruptedCommands.line(command));
        }

        /** Null once the child is gone. */
        String readLine() throws Exception {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    return output.readLine();
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }).get(WAIT_SECONDS, TimeUnit.SECONDS);
        }

        Long readAdmission() throws Exception {
            String line = readLine();
            if (line == null || !line.contains(" ")) {
                return null;
            }
            String[] words = line.split(" ");
            assertEquals(Outcome.ADMITTED.name(), words[0]);
            return Long.valueOf(words[1]);
        }

        void kill() throws InterruptedException {
            assertTrue(process.isAlive(), "the child should still be running");
            // Process.destroyForcibly would also discard output that has not been read yet.
            process.toHandle().destroyForcibly();
            assertTrue(process.waitFor(WAIT_SECONDS, TimeUnit.SECONDS));
            assertEquals(KILLED_BY_SIGKILL, process.exitValue());
        }

        @Override
        public void close() {
            process.destroyForcibly();
            process.onExit().orTimeout(WAIT_SECONDS, TimeUnit.SECONDS).join();
        }
    }
}
