package splittheline.organizer.server;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Iterator;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import splittheline.organizer.server.Refusal.Code;
import splittheline.qr.QrReader;
import splittheline.qr.QrSymbol;

/** Codes as pictures, for the organizer's screen and from the organizer's camera. */
final class Pictures {
    private static final int PIXELS_PER_MODULE = 8;
    private static final long MOST_PIXELS = 50_000_000;
    /** Photos are often far larger than a code needs, and are easier to read when reduced. */
    private static final int[] REDUCTIONS = {1, 2, 3, 4, 6};

    private Pictures() {}

    static byte[] png(QrSymbol symbol) {
        int size = (symbol.size() + 2 * QrSymbol.QUIET_ZONE) * PIXELS_PER_MODULE;
        BufferedImage picture = new BufferedImage(size, size, BufferedImage.TYPE_BYTE_GRAY);
        picture.getRaster().setDataElements(0, 0, size, size, symbol.luminance(PIXELS_PER_MODULE));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            ImageIO.write(picture, "png", out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    /** The bytes of the one code in a picture. */
    static byte[] read(byte[] picture) {
        BufferedImage decoded = decode(picture);
        for (int reduction : REDUCTIONS) {
            byte[] payload = read(decoded, reduction);
            if (payload != null) {
                return payload;
            }
        }
        throw new Refusal(Code.NO_CODE_FOUND, "there is no readable code in the picture");
    }

    /** Asks for the size first, because a small file can claim to be an enormous picture. */
    private static BufferedImage decode(byte[] picture) {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(picture))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (readers.hasNext()) {
                ImageReader reader = readers.next();
                try {
                    reader.setInput(in, true, true);
                    if ((long) reader.getWidth(0) * reader.getHeight(0) > MOST_PIXELS) {
                        throw new Refusal(Code.TOO_LARGE, "the picture has too many pixels");
                    }
                    return reader.read(0);
                } finally {
                    reader.dispose();
                }
            }
        } catch (IOException | IllegalArgumentException e) {
            throw new Refusal(Code.NO_CODE_FOUND, "the picture cannot be opened");
        }
        throw new Refusal(Code.NO_CODE_FOUND, "this is not a picture");
    }

    private static byte[] read(BufferedImage picture, int reduction) {
        int width = picture.getWidth() / reduction;
        int height = picture.getHeight() / reduction;
        if (width == 0 || height == 0) {
            return null;
        }
        BufferedImage grey = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D graphics = grey.createGraphics();
        graphics.setRenderingHint(
                RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        graphics.drawImage(picture, 0, 0, width, height, null);
        graphics.dispose();
        byte[] luminance = (byte[]) grey.getRaster().getDataElements(0, 0, width, height, null);
        return new QrReader().read(luminance, width, width, height);
    }
}
