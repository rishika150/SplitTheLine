package splittheline.verification;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import splittheline.core.EventManifest;
import splittheline.core.EventStart;
import splittheline.core.GrantChain;
import splittheline.core.JournalEntry;
import splittheline.core.JournalEntry.Kind;
import splittheline.core.ProtocolException;
import splittheline.core.Receipt;
import splittheline.core.SignedManifest;
import splittheline.core.TransferRequest;

/**
 * The journals of three Android emulators after a lane went from A to E to F. Their messages were
 * signed inside the Android Keystore, with keys that never left it. The JVM has to go on accepting
 * them as they are.
 */
class AndroidRecordsTest {
    private final Properties records = new Properties();
    private EventManifest manifest;

    @BeforeEach
    void readTheManifest() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("android-keystore-v1.properties")) {
            records.load(in);
        }
        SignedManifest signed = SignedManifest.decode(
                HexFormat.of().parseHex(records.getProperty("manifest")));
        signed.verify(signed.manifest().issuerKey());
        manifest = signed.manifest();
    }

    @Test
    void everyJournalIsAnUnbrokenChain() {
        for (int device : new int[] {1, 5, 6}) {
            JournalEntry previous = null;
            for (String[] saved : journal(device)) {
                previous = JournalEntry.after(previous, manifest, device, Kind.valueOf(saved[0]),
                        bytes(saved[1]), bytes(saved[2]));
                assertEquals(saved[3], HexFormat.of().formatHex(previous.digest().toByteArray()));
            }
        }
    }

    @Test
    void everySignatureOfAKeystoreKeyVerifies() throws Exception {
        TransferRequest request = TransferRequest.decode(body(5, Kind.REQUESTED));
        request.verify(manifest);
        byte[] first = body(1, Kind.EXPORTED);
        GrantChain.decode(first).verifyFor(manifest, 5);
        assertArrayEquals(first, body(5, Kind.IMPORTED));
        Receipt.decode(body(1, Kind.ACKNOWLEDGED)).verify(manifest);

        TransferRequest.decode(body(6, Kind.REQUESTED)).verify(manifest);
        byte[] second = body(5, Kind.EXPORTED);
        GrantChain chain = GrantChain.decode(second);
        chain.verifyFor(manifest, 6);
        assertEquals(2, chain.hops().size());
        assertArrayEquals(second, body(6, Kind.IMPORTED));
        assertTrue(Receipt.decode(body(5, Kind.ACKNOWLEDGED)).isFor(chain.last()));
        for (int device : new int[] {1, 5, 6}) {
            EventStart.decode(body(device, Kind.OPENED)).verify(manifest);
        }
    }

    @Test
    void aChangedMessageIsRefused() {
        byte[] request = body(5, Kind.REQUESTED);
        request[45] ^= 1;
        assertThrows(ProtocolException.class,
                () -> TransferRequest.decode(request).verify(manifest));
    }

    private byte[] body(int device, Kind kind) {
        return journal(device).stream().filter(saved -> saved[0].equals(kind.name()))
                .map(saved -> bytes(saved[2])).findFirst().orElseThrow();
    }

    /** Kind, operation ID, body and digest of each entry. */
    private List<String[]> journal(int device) {
        List<String[]> entries = new ArrayList<>();
        String name = String.valueOf((char) ('A' + device - 1));
        for (int sequence = 1; records.containsKey(name + "." + sequence); sequence++) {
            entries.add(records.getProperty(name + "." + sequence).split(" "));
        }
        assertTrue(entries.size() > 2);
        return entries;
    }

    private static byte[] bytes(String hex) {
        return HexFormat.of().parseHex(hex);
    }
}
