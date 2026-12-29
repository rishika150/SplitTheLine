import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import javax.imageio.ImageIO;

/**
 * Holds a picture in front of an emulator's camera, by writing the file that this camera shows.
 *
 * <p>The emulator (37.3.10 with an Android 17 image) fills a wide frame with the file. An app that is
 * held upright sees the full height of that frame, but only the part from 13% to 43% of its width.
 *
 * <p>{@code java Frame.java CAMERA_FILE [PICTURE]}. Without a picture there is only a grey wall.
 */
final class Frame {
    private static final int WIDTH = 2560;
    private static final int HEIGHT = 1440;
    private static final int CENTER = 726;
    private static final int VISIBLE_WIDTH = 700;

    public static void main(String[] arguments) throws Exception {
        BufferedImage frame = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = frame.createGraphics();
        graphics.setColor(new Color(0x9A9A9A));
        graphics.fillRect(0, 0, WIDTH, HEIGHT);
        if (arguments.length > 1) {
            BufferedImage picture = ImageIO.read(Path.of(arguments[1]).toFile());
            double scale = Math.min(
                    (double) VISIBLE_WIDTH / picture.getWidth(), (double) HEIGHT / picture.getHeight());
            int width = (int) (picture.getWidth() * scale);
            int height = (int) (picture.getHeight() * scale);
            graphics.setRenderingHint(
                    RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.drawImage(
                    picture, CENTER - width / 2, (HEIGHT - height) / 2, width, height, null);
        }
        graphics.dispose();
        // The camera must never open a file that is only half written.
        Path target = Path.of(arguments[0]).toAbsolutePath();
        Path complete = target.resolveSibling(target.getFileName() + ".new");
        ImageIO.write(frame, "png", complete.toFile());
        Files.move(complete, target, StandardCopyOption.ATOMIC_MOVE);
    }
}
