package splittheline.verification;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.EncodeHintType;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.Result;
import com.google.zxing.ResultMetadataType;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.google.zxing.qrcode.decoder.Mode;
import com.google.zxing.qrcode.encoder.ByteMatrix;
import com.google.zxing.qrcode.encoder.Encoder;
import com.google.zxing.qrcode.encoder.QRCode;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Random;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import splittheline.core.GrantChain;
import splittheline.core.SampleEvent;

/**
 * Sends bytes through a QR image on disk. It says nothing about reading one with a camera.
 *
 * <p>At six pixels per module, ZXing's detector cannot read roughly one in a hundred of these
 * symbols, although they are valid and can be read when drawn much smaller. Which ones depends on the
 * pattern of modules, so the sender checks its own image and, if needed, draws the same bytes again
 * under another of the eight standard masks.
 */
class QrTransportTest {
    private static final int MAX_VERSION = 20;
    private static final int QUIET_ZONE = 4;
    private static final int PIXELS_PER_MODULE = 6;
    private static final int MASKS = 8;
    private static final int AUTOMATIC_MASK = -1;
    /** Seed of a payload that ZXing 3.6.0 cannot read back under the mask it chooses itself. */
    private static final long UNREADABLE_SEED = 34;
    private static final Path IMAGES = Path.of("build", "qr");

    private final SampleEvent event = new SampleEvent();

    @Test
    void signedTwoHopChainRoundTrips() throws Exception {
        byte[] sent = event.twoHops().encoded();

        byte[] received = roundTrip("signed-two-hop", sent);

        event.verify(GrantChain.decode(received));
    }

    @Test
    void validlySignedMaximumChainRoundTrips() throws Exception {
        byte[] sent = event.longestTwoHops().encoded();
        assertEquals(361, sent.length);

        byte[] received = roundTrip("signed-two-hop-maximum", sent);

        event.verify(GrantChain.decode(received));
    }

    /** Covers every byte value. This is a transport fixture and not a grant. */
    @Test
    void binaryBoundaryFixtureRoundTrips() throws Exception {
        byte[] sent = new byte[361];
        for (int i = 0; i < sent.length; i++) {
            sent[i] = (byte) i;
        }

        roundTrip("binary-boundary", sent);
    }

    @Test
    void unreadableSymbolIsReadableUnderAnotherMask() throws Exception {
        byte[] payload = seededPayload(UNREADABLE_SEED);
        assertThrows(ReaderException.class,
                () -> decode(render(encode(payload, AUTOMATIC_MASK).getMatrix())));

        QRCode redrawn = encodeReadable(payload);

        assertArrayEquals(payload, onlyByteSegment(decode(render(redrawn.getMatrix()))));
        System.out.printf("evidence: qr unreadable symbol redrawn with mask %d, same %d bytes%n",
                redrawn.getMaskPattern(), payload.length);
    }

    @Test
    void everySampledPayloadIsReadableUnderSomeMask() throws Exception {
        int samples = 500;
        int redrawn = 0;
        for (int seed = 0; seed < samples; seed++) {
            byte[] payload = seededPayload(seed);
            int automatic = encode(payload, AUTOMATIC_MASK).getMaskPattern();
            if (encodeReadable(payload).getMaskPattern() != automatic) {
                redrawn++;
            }
        }
        System.out.printf("evidence: qr %d payloads readable, %d needed another mask%n",
                samples, redrawn);
    }

    private static byte[] roundTrip(String name, byte[] payload) throws Exception {
        QRCode code = encodeReadable(payload);
        int version = code.getVersion().getVersionNumber();
        assertEquals(Mode.BYTE, code.getMode());
        assertTrue(version <= MAX_VERSION, "version " + version);

        BufferedImage image = render(code.getMatrix());
        Files.createDirectories(IMAGES);
        Path file = IMAGES.resolve(name + ".png");
        ImageIO.write(image, "png", file.toFile());

        Result result = decode(ImageIO.read(file.toFile()));
        Map<ResultMetadataType, Object> metadata = result.getResultMetadata();
        assertEquals("Q", metadata.get(ResultMetadataType.ERROR_CORRECTION_LEVEL));
        assertNull(metadata.get(ResultMetadataType.STRUCTURED_APPEND_SEQUENCE));
        byte[] received = onlyByteSegment(result);
        assertArrayEquals(payload, received);

        System.out.printf(
                "evidence: qr %s payload=%d version=%d modules=%d image=%dpx mask=%d equal=true%n",
                name, received.length, version, code.getMatrix().getWidth(), image.getWidth(),
                code.getMaskPattern());
        return received;
    }

    /** Fails if no mask is readable, and at once if any symbol is read as different bytes. */
    private static QRCode encodeReadable(byte[] payload) throws Exception {
        for (int mask = AUTOMATIC_MASK; mask < MASKS; mask++) {
            QRCode code = encode(payload, mask);
            try {
                Result result = decode(render(code.getMatrix()));
                assertArrayEquals(payload, onlyByteSegment(result));
                return code;
            } catch (ReaderException unreadable) {
                // Try the next mask.
            }
        }
        return fail("no mask gave a readable symbol");
    }

    private static QRCode encode(byte[] payload, int mask) throws Exception {
        // ISO-8859-1 maps each byte to one character. Naming it as a hint would add an ECI header.
        String characters = new String(payload, StandardCharsets.ISO_8859_1);
        Map<EncodeHintType, Object> hints =
                mask == AUTOMATIC_MASK ? Map.of() : Map.of(EncodeHintType.QR_MASK_PATTERN, mask);
        return Encoder.encode(characters, ErrorCorrectionLevel.Q, hints);
    }

    private static byte[] onlyByteSegment(Result result) {
        List<?> segments =
                (List<?>) result.getResultMetadata().get(ResultMetadataType.BYTE_SEGMENTS);
        assertEquals(1, segments.size());
        return (byte[]) segments.get(0);
    }

    private static byte[] seededPayload(long seed) {
        byte[] payload = new byte[361];
        new Random(seed).nextBytes(payload);
        payload[0] = 2;
        return payload;
    }

    private static BufferedImage render(ByteMatrix modules) {
        int size = (modules.getWidth() + 2 * QUIET_ZONE) * PIXELS_PER_MODULE;
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_BYTE_BINARY);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int column = x / PIXELS_PER_MODULE - QUIET_ZONE;
                int row = y / PIXELS_PER_MODULE - QUIET_ZONE;
                boolean inside = column >= 0 && column < modules.getWidth()
                        && row >= 0 && row < modules.getHeight();
                boolean dark = inside && modules.get(column, row) == 1;
                image.setRGB(x, y, dark ? 0xFF000000 : 0xFFFFFFFF);
            }
        }
        return image;
    }

    private static Result decode(BufferedImage image) throws ReaderException {
        int width = image.getWidth();
        int height = image.getHeight();
        int[] pixels = image.getRGB(0, 0, width, height, null, 0, width);
        BinaryBitmap bitmap = new BinaryBitmap(
                new HybridBinarizer(new RGBLuminanceSource(width, height, pixels)));
        return new QRCodeReader().decode(bitmap, Map.of(
                DecodeHintType.POSSIBLE_FORMATS, List.of(BarcodeFormat.QR_CODE),
                DecodeHintType.TRY_HARDER, true));
    }
}
