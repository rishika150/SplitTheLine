package splittheline.verification;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Base64;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import splittheline.core.GrantChain;
import splittheline.core.SampleEvent;
import splittheline.verification.InterruptedExport.StopAt;

/** Real database files. Killing a process does not test what a disk keeps after losing power. */
class PersistenceTest {
    private static final byte[] BITMAP = SampleEvent.used(19);
    private static final int KILLED_BY_SIGKILL = 128 + 9;

    @TempDir Path directory;

    private final SampleEvent event = new SampleEvent();
    private Path file;

    @BeforeEach
    void createDatabase() throws Exception {
        file = directory.resolve("scanner.db");
        try (HandoverStore store = HandoverStore.open(file)) {
            store.createWithLiveGroup(BITMAP);
        }
    }

    @Test
    void everyWriterConnectionIsWalWithFullSync() throws Exception {
        try (HandoverStore first = HandoverStore.open(file);
                HandoverStore second = HandoverStore.open(file)) {
            for (HandoverStore store : new HandoverStore[] {first, second}) {
                assertEquals("wal", store.pragma("journal_mode"));
                assertEquals("2", store.pragma("synchronous"));
            }
        }
        try (HandoverStore reopened = HandoverStore.open(file)) {
            assertEquals("wal", reopened.pragma("journal_mode"));
            assertEquals("2", reopened.pragma("synchronous"));
            System.out.printf("evidence: sqlite journal_mode=%s synchronous=%s%n",
                    reopened.pragma("journal_mode"), reopened.pragma("synchronous"));
        }
    }

    @Test
    void weakerWriterSettingsAreDetected() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file);
                Statement sql = connection.createStatement()) {
            sql.execute("PRAGMA synchronous = NORMAL");
            assertThrows(IllegalStateException.class,
                    () -> HandoverStore.requireDurable(connection));
        }
    }

    @Test
    void failureBeforeCommitLeavesTheGroupLive() throws Exception {
        try (HandoverStore store = HandoverStore.open(file)) {
            IOException failure = assertThrows(IOException.class, () -> store.relinquish(
                    this::sign,
                    envelope -> {
                        // All three writes are present inside the transaction.
                        assertSpent(envelope, store.read());
                        throw new IOException("injected");
                    }));
            assertEquals("injected", failure.getMessage());
            assertLive(store.read());
        }
        try (HandoverStore reopened = HandoverStore.open(file)) {
            assertLive(reopened.read());
        }
    }

    /**
     * Makes SQLite refuse each of the three writes in turn. ABORT undoes one statement. ROLLBACK ends
     * the whole transaction, as SQLite may also do by itself when the disk is full or failing.
     */
    @Test
    void refusedWriteLeavesTheGroupLiveAndReportsItsCause() throws Exception {
        for (String write : new String[] {
            "UPDATE ON holding", "INSERT ON outgoing_grant", "INSERT ON journal"
        }) {
            for (String action : new String[] {"ABORT", "ROLLBACK"}) {
                String fault = write + " " + action;
                execute("CREATE TRIGGER refuse BEFORE " + write
                        + " BEGIN SELECT RAISE(" + action + ", 'injected'); END");
                try (HandoverStore store = HandoverStore.open(file)) {
                    SQLException failure = assertThrows(SQLException.class,
                            () -> store.relinquish(this::sign, envelope -> {}), fault);
                    assertTrue(failure.getMessage().contains("injected"),
                            fault + " was reported as: " + failure.getMessage());
                    assertLive(store.read());
                }
                try (HandoverStore reopened = HandoverStore.open(file)) {
                    assertLive(reopened.read());
                }
                execute("DROP TRIGGER refuse");
            }
        }
        try (HandoverStore store = HandoverStore.open(file)) {
            assertSpent(store.relinquish(this::sign, envelope -> {}), store.read());
        }
    }

    @Test
    void committedExportSurvivesRestartAndRereadsIdentically() throws Exception {
        byte[] exported;
        try (HandoverStore store = HandoverStore.open(file)) {
            exported = store.relinquish(this::sign, envelope -> {});
        }
        try (HandoverStore reopened = HandoverStore.open(file)) {
            assertSpent(exported, reopened.read());
            for (int i = 0; i < 3; i++) {
                assertArrayEquals(exported, reopened.relinquish(
                        bitmap -> fail("a saved grant must not be signed again"),
                        envelope -> fail("a saved grant must not be stored again")));
            }
            assertSpent(exported, reopened.read());
        }
        event.verify(GrantChain.decode(exported));
    }

    @Test
    void processKilledBeforeCommitLeavesTheGroupLive() throws Exception {
        try (Child child = Child.start(file, StopAt.BEFORE_COMMIT)) {
            // The child holds the writer lock, so its transaction really is open.
            try (HandoverStore other = HandoverStore.open(file)) {
                assertLive(other.read());
                SQLException busy = assertThrows(SQLException.class,
                        () -> other.relinquish(this::sign, envelope -> {}));
                assertTrue(busy.getMessage().contains("SQLITE_BUSY"), busy.getMessage());
            }
            child.kill();
        }

        try (HandoverStore recovered = HandoverStore.open(file)) {
            assertLive(recovered.read());
            byte[] exported = recovered.relinquish(this::sign, envelope -> {});
            assertSpent(exported, recovered.read());
        }
        System.out.println("evidence: killed before commit, recovered LIVE with no grant");
    }

    @Test
    void processKilledAfterCommitKeepsTheExactGrant() throws Exception {
        byte[] exported;
        long walBytes;
        try (Child child = Child.start(file, StopAt.AFTER_COMMIT)) {
            child.kill();
            exported = child.envelope;
            GrantChain.decode(exported).verify(child.manifestDigest, SampleEvent.BLUE_02,
                    SampleEvent.A, device -> device == SampleEvent.A ? child.publicKey : null);
            walBytes = Files.size(directory.resolve("scanner.db-wal"));
            assertTrue(walBytes > 0, "the commit should still be in the write-ahead log");
        }

        try (HandoverStore recovered = HandoverStore.open(file)) {
            assertSpent(exported, recovered.read());
            assertArrayEquals(exported, recovered.relinquish(
                    bitmap -> fail("a saved grant must not be signed again"), envelope -> {}));
        }
        System.out.printf("evidence: killed after commit, recovered SPENT with the same %d bytes"
                + " from a %d-byte log%n", exported.length, walBytes);
    }

    private void execute(String command) throws SQLException {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file);
                Statement sql = connection.createStatement()) {
            sql.execute(command);
        }
    }

    private byte[] sign(byte[] bitmap) throws Exception {
        return GrantChain.of(event.sign(event.firstHop(bitmap))).encoded();
    }

    private static void assertLive(HandoverStore.State state) {
        assertEquals("LIVE", state.status());
        assertArrayEquals(BITMAP, state.bitmap());
        assertNull(state.envelope());
        assertEquals(0, state.journalRows());
    }

    private static void assertSpent(byte[] envelope, HandoverStore.State state) {
        assertEquals("SPENT", state.status());
        assertArrayEquals(BITMAP, state.bitmap());
        assertArrayEquals(envelope, state.envelope());
        assertEquals(1, state.journalRows());
    }

    /** A JVM started by this test and always killed by it. */
    private static final class Child implements AutoCloseable {
        private static final long WAIT_SECONDS = 20;

        private final Process process;
        private byte[] manifestDigest;
        private PublicKey publicKey;
        private byte[] envelope;

        private Child(Process process) {
            this.process = process;
        }

        static Child start(Path database, StopAt stopAt) throws Exception {
            String classPath = String.join(File.pathSeparator,
                    locationOf(InterruptedExport.class),
                    locationOf(GrantChain.class),
                    locationOf(SampleEvent.class),
                    locationOf(Class.forName("org.sqlite.JDBC")));
            Child child = new Child(new ProcessBuilder(
                    Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "--enable-native-access=ALL-UNNAMED",
                    // A killed JVM cannot delete its unpacked native library, so keep it with the test.
                    "-Dorg.sqlite.tmpdir=" + database.getParent(),
                    "-cp", classPath,
                    InterruptedExport.class.getName(), database.toString(), stopAt.name())
                    .redirectError(ProcessBuilder.Redirect.INHERIT)
                    .start());
            try {
                child.awaitBarrier();
                return child;
            } catch (Exception | Error e) {
                child.close();
                throw e;
            }
        }

        private void awaitBarrier() throws Exception {
            BufferedReader output = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.US_ASCII));
            String line = CompletableFuture.supplyAsync(() -> {
                try {
                    return output.readLine();
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }).get(WAIT_SECONDS, TimeUnit.SECONDS);
            assertNotNull(line, "the child exited before its barrier");
            String[] fields = line.split(" ");
            assertEquals(InterruptedExport.BARRIER, fields[0]);
            Base64.Decoder base64 = Base64.getDecoder();
            manifestDigest = base64.decode(fields[1]);
            publicKey = KeyFactory.getInstance("EC")
                    .generatePublic(new X509EncodedKeySpec(base64.decode(fields[2])));
            envelope = base64.decode(fields[3]);
        }

        void kill() throws InterruptedException {
            assertTrue(process.isAlive(), "the child should be waiting at its barrier");
            process.destroyForcibly();
            assertTrue(process.waitFor(WAIT_SECONDS, TimeUnit.SECONDS));
            assertEquals(KILLED_BY_SIGKILL, process.exitValue());
        }

        @Override
        public void close() {
            process.destroyForcibly();
            process.onExit().orTimeout(WAIT_SECONDS, TimeUnit.SECONDS).join();
        }

        private static String locationOf(Class<?> type) throws Exception {
            return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI())
                    .toString();
        }
    }
}
