package splittheline.verification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import splittheline.core.JournalEntry;
import splittheline.core.scanner.LocalSnapshot;
import splittheline.core.scanner.LocalSnapshot.GroupView;
import splittheline.core.scanner.LocalSnapshot.Status;
import splittheline.core.scanner.NonceSource;
import splittheline.core.scanner.Scanner;
import splittheline.sqlite.SqliteScannerStore;

/**
 * Opens the databases that three phones wrote with Room, using the engine and the store of the JVM.
 * Opening replays every journal and verifies every signature, here those of Android Keystore keys.
 *
 * <p>Run {@code verification/emulators/handover.py} first, and then {@code ./gradlew
 * :verification:phoneRecords}.
 */
@EnabledIfSystemProperty(named = "phones", matches = ".+")
class PhoneRecordsTest {
    @TempDir Path copies;

    @Test
    void theJvmReadsAndVerifiesWhatThePhonesStored() throws Exception {
        Map<String, LocalSnapshot> phones = new TreeMap<>();
        Map<String, String> journals = new TreeMap<>();
        List<Long> admitted = new ArrayList<>();
        List<String> records = new ArrayList<>();
        for (String name : List.of("A", "E", "F")) {
            try (SqliteScannerStore store = SqliteScannerStore.open(copy(name))) {
                Scanner scanner = Scanner.open(store, record -> {
                    throw new AssertionError("nothing is signed here");
                }, NonceSource.secure(), (failure, cause) -> {
                    throw new AssertionError(cause);
                });
                assertEquals(name.charAt(0) - 'A' + 1, scanner.device());
                phones.put(name, scanner.snapshot());
                journals.put(name, scanner.journalAfter(0).stream()
                        .map(entry -> entry.kind().name()).collect(Collectors.joining(" ")));
                if (records.isEmpty()) {
                    records.add("manifest=" + HexFormat.of().formatHex(store.read(
                            tx -> tx.enrollment().orElseThrow().manifest().encoded())));
                }
                for (JournalEntry entry : scanner.journalAfter(0)) {
                    write(records, name, entry);
                    if (entry.kind() == JournalEntry.Kind.ADMITTED) {
                        admitted.add(Long.parseLong(entry.body().toString(), 16));
                    }
                }
            }
        }

        assertEquals("ENROLLED OPENED ADMITTED EXPORTED ADMITTED ACKNOWLEDGED", journals.get("A"));
        assertEquals("ENROLLED OPENED REQUESTED IMPORTED ADMITTED EXPORTED ACKNOWLEDGED",
                journals.get("E"));
        assertEquals("ENROLLED OPENED REQUESTED IMPORTED ADMITTED", journals.get("F"));
        assertEquals(List.of(145L, 1L, 146L, 147L), admitted);
        assertEquals(Status.SENT_CONFIRMED, blue02(phones, "A").status());
        assertEquals(Status.SENT_CONFIRMED, blue02(phones, "E").status());
        assertEquals(Status.ACTIVE, blue02(phones, "F").status());
        for (int position : new int[] {19, 20, 21}) {
            assertTrue(blue02(phones, "F").used().orElseThrow().isUsed(position));
        }
        assertEquals(3, blue02(phones, "F").used().orElseThrow().count());
        journals.forEach((name, journal) -> System.out.println("evidence: " + name + " " + journal));
        Files.write(Path.of("build", "phones.properties"), records);
    }

    /** In the form of the fixture that {@link AndroidRecordsTest} reads. */
    private static void write(List<String> records, String name, JournalEntry entry) {
        records.add(name + "." + entry.sequence() + "=" + entry.kind() + " "
                + HexFormat.of().formatHex(entry.operationId().toByteArray()) + " "
                + HexFormat.of().formatHex(entry.body().toByteArray()) + " "
                + HexFormat.of().formatHex(entry.digest().toByteArray()));
    }

    private static GroupView blue02(Map<String, LocalSnapshot> phones, String name) {
        return phones.get(name).group(1).orElseThrow();
    }

    /** The originals stay as they came from the phones. */
    private Path copy(String name) throws Exception {
        Path directory = Path.of(System.getProperty("phones"));
        for (String file : List.of(name + ".db", name + ".db-wal")) {
            if (Files.exists(directory.resolve(file))) {
                Files.copy(directory.resolve(file), copies.resolve(file),
                        StandardCopyOption.REPLACE_EXISTING);
            }
        }
        return copies.resolve(name + ".db");
    }
}
