package splittheline.organizer;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import splittheline.qr.QrReader;
import splittheline.qr.QrSymbol;

/** QR symbols as picture files. */
final class Pictures {
    private static final int PIXELS_PER_MODULE = 10;
    /** Photos are often far larger than the symbol needs, and are easier to read when reduced. */
    private static final int[] REDUCTIONS = {1, 2, 3, 4, 6};

    private Pictures() {}

    static void write(QrSymbol symbol, Path file) throws IOException {
        int size = (symbol.size() + 2 * QrSymbol.QUIET_ZONE) * PIXELS_PER_MODULE;
        BufferedImage picture = new BufferedImage(size, size, BufferedImage.TYPE_BYTE_GRAY);
        picture.getRaster().setDataElements(
                0, 0, size, size, symbol.luminance(PIXELS_PER_MODULE));
        ImageIO.write(picture, "png", file.toFile());
    }

    /** Reads the one symbol in a screenshot or a photo. */
    static byte[] read(Path file) throws IOException {
        BufferedImage picture = ImageIO.read(file.toFile());
        if (picture == null) {
            throw new IOException("not a picture: " + file);
        }
        for (int reduction : REDUCTIONS) {
            byte[] payload = read(picture, reduction);
            if (payload != null) {
                return payload;
            }
        }
        throw new IOException("no readable code in " + file);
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
