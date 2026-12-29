package splittheline.verification;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.security.PublicKey;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import splittheline.core.ParityScript;
import splittheline.core.RecordSigner;
import splittheline.core.Venue;
import splittheline.core.scanner.ScannerStore;
import splittheline.core.scanner.StoreException;
import splittheline.sqlite.SqliteScannerStore;

/** The scanner app has the same test, with Room and keys from the Android Keystore. */
class ParityTest {
    @TempDir Path directory;

    @Test
    void theJvmComesToTheExpectedAccount() throws Exception {
        Map<Integer, SqliteScannerStore> open = new HashMap<>();
        assertEquals(String.join("\n", ParityScript.expected()),
                String.join("\n", ParityScript.play(new ParityScript.Platform() {
                    @Override
                    public ScannerStore open(int device) throws StoreException {
                        open.put(device, SqliteScannerStore.open(directory.resolve(device + ".db")));
                        return open.get(device);
                    }

                    @Override
                    public void close(int device) throws StoreException {
                        open.remove(device).close();
                    }

                    @Override
                    public PublicKey key(int device) {
                        return Venue.keyOf(device);
                    }

                    @Override
                    public RecordSigner signer(int device) {
                        return Venue.signer(device);
                    }
                })));
    }
}
