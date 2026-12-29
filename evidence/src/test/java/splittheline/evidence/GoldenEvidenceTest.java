package splittheline.evidence;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.InputStream;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import splittheline.core.EventManifest;
import splittheline.core.JournalEntry;
import splittheline.core.SignedManifest;
import splittheline.evidence.DeviceProof.Purpose;
import splittheline.evidence.EvidenceException.Problem;

/** Evidence from another implementation. It must stay readable as it is. */
class GoldenEvidenceTest {
    private final Properties golden = new Properties();
    private EventManifest manifest;

    @BeforeEach
    void readTheManifest() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("golden-evidence-v1.properties")) {
            golden.load(in);
        }
        SignedManifest signed = SignedManifest.decode(bytes("manifest"));
        signed.verify(signed.manifest().issuerKey());
        manifest = signed.manifest();
    }

    @Test
    void aFileOfTwoBatchesIsReadAndItsDigestsAreWorkedOutAlike() throws Exception {
        List<JournalEntry> entries = new ArrayList<>();
        List<EvidenceBatch> batches = new ArrayList<>();
        for (byte[] encoded : EvidenceFile.read(bytes("file"))) {
            EvidenceBatch batch = EvidenceBatch.open(encoded, manifest);
            assertEquals(1, batch.device());
            batches.add(batch);
            entries.addAll(batch.entries());
        }

        assertArrayEquals(bytes("batch.one"), batches.get(0).encoded());
        assertArrayEquals(bytes("batch.two"), batches.get(1).encoded());
        assertEquals(List.of("ENROLLED", "OPENED", "ADMITTED", "ADMITTED", "CLOSED"),
                entries.stream().map(entry -> entry.kind().name()).toList());
        for (JournalEntry entry : entries) {
            assertArrayEquals(bytes("journal." + entry.sequence() + ".digest"),
                    entry.digest().toByteArray());
        }
        assertEquals(List.of(
                new RefusedScan(1, 3, RefusedScan.Reason.ALREADY_ADMITTED, Optional.of(145L)),
                new RefusedScan(2, 3, RefusedScan.Reason.INVALID_TICKET, Optional.empty())),
                batches.get(0).refusals());
        assertEquals(entries.get(4).digest(), batches.get(1).finalHead().orElseThrow().digest());
    }

    @Test
    void anotherVersionIsRefused() {
        byte[] batch = bytes("batch.one");
        batch[4] = 2;
        assertEquals(Problem.MALFORMED, assertThrows(EvidenceException.class,
                () -> EvidenceBatch.open(batch, manifest)).problem());
        byte[] file = bytes("file");
        file[4] = 2;
        assertEquals(Problem.MALFORMED,
                assertThrows(EvidenceException.class, () -> EvidenceFile.read(file)).problem());
    }

    @Test
    void bothProofsVerify() throws Exception {
        byte[] encoded = bytes("device.public");
        PublicKey key = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(encoded));
        DeviceProof.verify(
                Purpose.PAIRING, bytes("challenge"), encoded, key, bytes("proof.pairing"));
        DeviceProof.verify(Purpose.REQUEST, bytes("challenge"),
                DeviceProof.request("POST", "/v1/events/x/evidence", new byte[] {7, 8}), key,
                bytes("proof.request"));
    }

    private byte[] bytes(String name) {
        return HexFormat.of().parseHex(golden.getProperty(name));
    }
}
