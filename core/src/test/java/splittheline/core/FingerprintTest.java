package splittheline.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.Test;

class FingerprintTest {
    private final EventManifest manifest = Venue.northLawn().manifest();

    @Test
    void anEventHasTheStartOfItsDigestInGroupsOfFour() {
        String digits = Bytes.of(manifest.digest()).toString().substring(0, 20);

        assertEquals(24, Fingerprint.of(manifest).length());
        assertEquals(digits, Fingerprint.of(manifest).replace(" ", "").toLowerCase());
        assertNotEquals(Fingerprint.of(manifest), Fingerprint.of(Venue.northLawn().manifest()));
    }

    @Test
    void aKeyHasTheSameOneHoweverItWasObtained() throws Exception {
        assertEquals(Fingerprint.of(Venue.keyOf(Venue.A)),
                Fingerprint.of(EventManifest.decode(manifest.encoded()).keyOf(Venue.A)));
        assertNotEquals(Fingerprint.of(Venue.keyOf(Venue.A)), Fingerprint.of(Venue.keyOf(Venue.E)));
    }
}
