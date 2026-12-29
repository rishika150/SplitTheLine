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
