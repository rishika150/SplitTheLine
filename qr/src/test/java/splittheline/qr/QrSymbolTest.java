package splittheline.qr;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;
import splittheline.core.SampleEvent;
import splittheline.core.Venue;

/** Symbols are drawn and read in memory. That says nothing about a camera. */
class QrSymbolTest {
    /** Seed of a payload that ZXing 3.6.0 cannot read back under the mask it chooses itself. */
    private static final long UNREADABLE_SEED = 34;

    @Test
    void theLargestGrantFitsAndComesBack() throws Exception {
        byte[] sent = new SampleEvent().longestTwoHops().encoded();
        QrSymbol symbol = QrSymbol.of(sent);

        assertEquals(361, sent.length);
        assertEquals(17, symbol.version());
        assertArrayEquals(sent, read(symbol, 6, 0));
    }

    @Test
    void theStandardEventFitsAndComesBack() {
        byte[] sent = Venue.northLawn().signedManifest().toByteArray();
        QrSymbol symbol = QrSymbol.ofEvent(sent);

        assertTrue(symbol.version() <= QrSymbol.MAX_VERSION);
        assertArrayEquals(sent, read(symbol, 6, 0));
    }

    @Test
    void anUnreadableSymbolIsDrawnUnderAnotherMask() {
        byte[] payload = new byte[361];
        new Random(UNREADABLE_SEED).nextBytes(payload);
        payload[0] = 2;

        assertArrayEquals(payload, read(QrSymbol.of(payload), 6, 0));
    }

    /**
     * As a camera sees them: turned by a quarter, and scaled to something that is no whole number. A ticket
     * that was overlooked at one distance stopped a whole event on an emulator.
     */
    @Test
    void aSecondLookFindsWhatTheFirstOneOverlooks() {
        int samples = 400;
        int overlookedOnce = 0;
        int overlooked = 0;
        for (int seed = 0; seed < samples; seed++) {
            byte[] payload = new byte[109];
            new Random(seed).nextBytes(payload);
            byte[] picture = turnedAndScaled(QrSymbol.of(payload), 6.6);
            QrReader reader = new QrReader();
            overlookedOnce += reader.readOnce(picture, SIDE, SIDE, SIDE) == null ? 1 : 0;
            byte[] read = reader.read(picture, SIDE, SIDE, SIDE);
            overlooked += read == null ? 1 : 0;
            if (read != null) {
                assertArrayEquals(payload, read);
            }
        }
        assertTrue(overlookedOnce > 0, "the first look has become better, so this may not be needed");
        assertEquals(0, overlooked);
    }

    private static final int SIDE = 720;

    private static byte[] turnedAndScaled(QrSymbol symbol, double pixelsPerModule) {
        double start = (SIDE - symbol.size() * pixelsPerModule) / 2;
        byte[] picture = new byte[SIDE * SIDE];
        for (int y = 0; y < SIDE; y++) {
            for (int x = 0; x < SIDE; x++) {
                // The average of nine points, as a lens would blend them.
                int light = 0;
                for (int i = 0; i < 9; i++) {
                    double column = (y + (i / 3 - 1) / 3.0 - start) / pixelsPerModule;
                    double row = (SIDE - 1 - x + (i % 3 - 1) / 3.0 - start) / pixelsPerModule;
                    light += symbol.isDark((int) Math.floor(column), (int) Math.floor(row)) ? 0 : 28;
                }
                picture[y * SIDE + x] = (byte) light;
            }
        }
        return picture;
    }

    /** Cameras pad their rows. */
    @Test
    void rowsMayBeLongerThanThePicture() {
        byte[] sent = Venue.northLawn().ticket(145).toByteArray();

        assertArrayEquals(sent, read(QrSymbol.of(sent), 5, 24));
    }

    @Test
    void anythingLargerIsRefusedAndNeverCutShort() {
        assertThrows(IllegalArgumentException.class, () -> QrSymbol.of(new byte[2_000]));
        assertThrows(IllegalArgumentException.class, () -> QrSymbol.of(new byte[5_000]));
    }

    @Test
    void aPictureWithoutASymbolGivesNothing() {
        byte[] grey = new byte[200 * 200];
        Arrays.fill(grey, (byte) 0x80);
        assertNull(new QrReader().read(grey, 200, 200, 200));
    }

    @Test
    void theQuietZoneIsLight() {
        QrSymbol symbol = QrSymbol.of(new byte[] {1, 2, 3});
        int size = (symbol.size() + 2 * QrSymbol.QUIET_ZONE) * 2;
        byte[] picture = symbol.luminance(2);

        for (int i = 0; i < size * QrSymbol.QUIET_ZONE * 2; i++) {
            assertEquals((byte) 0xFF, picture[i]);
        }
        assertTrue(symbol.mask() >= 0 && symbol.mask() < 8);
        assertTrue(symbol.isDark(0, 0));
        assertTrue(!symbol.isDark(-1, 0) && !symbol.isDark(0, symbol.size()));
    }

    private static byte[] read(QrSymbol symbol, int pixelsPerModule, int padding) {
        int size = (symbol.size() + 2 * QrSymbol.QUIET_ZONE) * pixelsPerModule;
        byte[] picture = symbol.luminance(pixelsPerModule);
        byte[] padded = new byte[(size + padding) * size];
        for (int row = 0; row < size; row++) {
            System.arraycopy(picture, row * size, padded, row * (size + padding), size);
        }
        return new QrReader().read(padded, size + padding, size, size);
    }
}
