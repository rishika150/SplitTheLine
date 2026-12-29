package splittheline.evidence;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import splittheline.evidence.EvidenceException.Problem;

/**
 * Several batches in one file: "STLF", a version, then the size and the bytes of each batch. The file
 * itself is not signed. Each batch is, and a missing one shows as a gap in the journal.
 */
public final class EvidenceFile {
    public static final String EXTENSION = "evidence";
    /** Enough for more than 100,000 admissions. */
    public static final int MAX_SIZE = 16 * 1024 * 1024;

    private static final byte[] HEADER = "STLF\u0001".getBytes(StandardCharsets.US_ASCII);

    private EvidenceFile() {}

    public static byte[] write(List<EvidenceBatch> batches) {
        int size = HEADER.length;
        for (EvidenceBatch batch : batches) {
            size += Integer.BYTES + batch.encoded().length;
        }
        ByteBuffer out = ByteBuffer.allocate(size).put(HEADER);
        for (EvidenceBatch batch : batches) {
            out.putInt(batch.encoded().length).put(batch.encoded());
        }
        return out.array();
    }

    /** The batches as they are. None of them has been checked yet. */
    public static List<byte[]> read(byte[] file) throws EvidenceException {
        if (file.length > MAX_SIZE
                || !Arrays.equals(Arrays.copyOf(file, Math.min(file.length, HEADER.length)), HEADER)) {
            throw new EvidenceException(Problem.MALFORMED, "it is not an evidence file");
        }
        ByteBuffer in = ByteBuffer.wrap(file, HEADER.length, file.length - HEADER.length);
        List<byte[]> batches = new ArrayList<>();
        while (in.hasRemaining()) {
            int size = in.remaining() < Integer.BYTES ? -1 : in.getInt();
            if (size < 1 || size > in.remaining()) {
                throw new EvidenceException(Problem.MALFORMED, "the file was cut short");
            }
            byte[] batch = new byte[size];
            in.get(batch);
            batches.add(batch);
        }
        return batches;
    }
}
