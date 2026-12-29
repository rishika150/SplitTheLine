package splittheline.qr;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.Result;
import com.google.zxing.ResultMetadataType;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.util.List;
import java.util.Map;

/**
 * Finds one QR symbol in a picture and returns its exact bytes. Nothing is ever converted to text.
 * It says nothing about what the bytes are. That is for the records that they claim to be.
 *
 * <p>ZXing overlooks about one in a hundred valid symbols. Which ones depends on the pattern and on its
 * size in the picture, so somebody who holds still would wait in vain. Whatever is not found is looked for
 * once more in the same picture at half its size, where other symbols are the difficult ones.
 */
public final class QrReader {
    private static final Map<DecodeHintType, Object> HINTS = Map.of(
            DecodeHintType.POSSIBLE_FORMATS, List.of(BarcodeFormat.QR_CODE),
            DecodeHintType.TRY_HARDER, true);

    private final QRCodeReader reader = new QRCodeReader();

    /**
     * @param luminance one byte of brightness per pixel, such as the first plane of a camera image
     * @param rowStride bytes from the start of one row to the start of the next
     * @return null if there is no symbol, it cannot be read, or it is not one run of bytes
     */
    public byte[] read(byte[] luminance, int rowStride, int width, int height) {
        byte[] payload = readOnce(luminance, rowStride, width, height);
        return payload != null || width < 2 || height < 2 ? payload
                : readOnce(half(luminance, rowStride, width, height), width / 2, width / 2, height / 2);
    }

    /** Each pixel is the average of four. */
    private static byte[] half(byte[] luminance, int rowStride, int width, int height) {
        byte[] half = new byte[(width / 2) * (height / 2)];
        int to = 0;
        for (int y = 0; y + 1 < height; y += 2) {
            for (int x = 0; x + 1 < width; x += 2) {
                int from = y * rowStride + x;
                half[to++] = (byte) ((Byte.toUnsignedInt(luminance[from])
                        + Byte.toUnsignedInt(luminance[from + 1])
                        + Byte.toUnsignedInt(luminance[from + rowStride])
                        + Byte.toUnsignedInt(luminance[from + rowStride + 1])) / 4);
            }
        }
        return half;
    }

    /** One look, as another reader would take it. */
    byte[] readOnce(byte[] luminance, int rowStride, int width, int height) {
        BinaryBitmap picture = new BinaryBitmap(new HybridBinarizer(new PlanarYUVLuminanceSource(
                luminance, rowStride, height, 0, 0, width, height, false)));
        try {
            return onlyByteSegment(reader.decode(picture, HINTS));
        } catch (ReaderException e) {
            return null;
        } finally {
            reader.reset();
        }
    }

    private static byte[] onlyByteSegment(Result result) {
        Map<ResultMetadataType, Object> metadata = result.getResultMetadata();
        if (metadata == null
                || metadata.containsKey(ResultMetadataType.STRUCTURED_APPEND_SEQUENCE)) {
            return null;
        }
        List<?> segments = (List<?>) metadata.get(ResultMetadataType.BYTE_SEGMENTS);
        return segments == null || segments.size() != 1 ? null : (byte[]) segments.get(0);
    }
}
