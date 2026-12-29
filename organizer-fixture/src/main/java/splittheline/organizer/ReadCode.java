package splittheline.organizer;

import java.nio.file.Path;
import splittheline.core.Bytes;

/** Prints the bytes of the one code in a picture, for checks that compare two pictures. */
final class ReadCode {
    private ReadCode() {}

    public static void main(String[] arguments) throws Exception {
        for (byte b : Pictures.read(Path.of(arguments[0]))) {
            System.out.print(Bytes.of(new byte[] {b}));
        }
        System.out.println();
    }
}
