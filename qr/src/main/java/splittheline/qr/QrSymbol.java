package splittheline.qr;

import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.google.zxing.qrcode.encoder.ByteMatrix;
import com.google.zxing.qrcode.encoder.Encoder;
import com.google.zxing.qrcode.encoder.QRCode;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;

/**
 * Some bytes as a QR symbol of dark and light modules, to be drawn with a quiet zone around it.
 *
 * <p>ZXing's detector cannot read about one in a hundred of the larger symbols, although they are
 * valid. Which ones depends on the pattern. So each symbol is read back here, and if that fails the
 * same bytes are drawn again under another of the eight standard masks.
 */
public final class QrSymbol {
    /** Light modules that have to surround the symbol on every side. */
    public static final int QUIET_ZONE = 4;
    public static final int MAX_VERSION = 20;

    private static final int MASKS = 8;
    private static final int AUTOMATIC_MASK = -1;
    private static final int PIXELS_PER_MODULE_IN_CHECK = 6;

    private final ByteMatrix modules;
    private final int version;
    private final int mask;

    private QrSymbol(QRCode code) {
        this.modules = code.getMatrix();
        this.version = code.getVersion().getVersionNumber();
        this.mask = code.getMaskPattern();
    }

    /** For everything that is shown at the door. A quarter of the symbol may be unreadable. */
    public static QrSymbol of(byte[] payload) {
        return encode(payload, ErrorCorrectionLevel.Q);
    }

    /** For an event, which is larger and is read once, from a good print or screen. */
    public static QrSymbol ofEvent(byte[] payload) {
        return encode(payload, ErrorCorrectionLevel.M);
    }

    private static QrSymbol encode(byte[] payload, ErrorCorrectionLevel level) {
        QrSymbol automatic = encode(payload, level, AUTOMATIC_MASK);
        if (automatic.canBeRead(payload)) {
            return automatic;
        }
        for (int mask = 0; mask < MASKS; mask++) {
            QrSymbol symbol = encode(payload, level, mask);
            if (symbol.canBeRead(payload)) {
                return symbol;
            }
        }
        // Still a valid symbol, which another reader or a real camera may manage.
        return automatic;
    }

    private static QrSymbol encode(byte[] payload, ErrorCorrectionLevel level, int mask) {
        // ISO-8859-1 maps each byte to one character. Naming it as a hint would add an ECI header.
        String characters = new String(payload, StandardCharsets.ISO_8859_1);
        Map<EncodeHintType, Object> hints =
                mask == AUTOMATIC_MASK ? Map.of() : Map.of(EncodeHintType.QR_MASK_PATTERN, mask);
        QrSymbol symbol;
        try {
            symbol = new QrSymbol(Encoder.encode(characters, level, hints));
        } catch (WriterException e) {
            throw new IllegalArgumentException("cannot encode " + payload.length + " bytes", e);
        }
        if (symbol.version > MAX_VERSION) {
            throw new IllegalArgumentException(payload.length + " bytes need version "
                    + symbol.version + ", and " + MAX_VERSION + " is the largest");
        }
        return symbol;
    }

    private boolean canBeRead(byte[] payload) {
        int size = (size() + 2 * QUIET_ZONE) * PIXELS_PER_MODULE_IN_CHECK;
        // Other readers may be less patient than ours.
        byte[] read = new QrReader().readOnce(
                luminance(PIXELS_PER_MODULE_IN_CHECK), size, size, size);
        return Arrays.equals(payload, read);
    }

    /** The drawn symbol with its quiet zone, one byte of brightness per pixel. */
    public byte[] luminance(int pixelsPerModule) {
        int size = (size() + 2 * QUIET_ZONE) * pixelsPerModule;
        byte[] pixels = new byte[size * size];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                boolean dark = isDark(
                        x / pixelsPerModule - QUIET_ZONE, y / pixelsPerModule - QUIET_ZONE);
                pixels[y * size + x] = (byte) (dark ? 0 : 0xFF);
            }
        }
        return pixels;
    }

    /** Modules on each side, without the quiet zone. */
    public int size() {
        return modules.getWidth();
    }

    /** Everything outside the symbol is light. */
    public boolean isDark(int column, int row) {
        return column >= 0 && column < size() && row >= 0 && row < size()
                && modules.get(column, row) == 1;
    }

    public int version() {
        return version;
    }

    public int mask() {
        return mask;
    }
}
