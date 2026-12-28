package splittheline.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import splittheline.core.ProtocolException.Reason;

class GrantTest {
    /** Record and ID were produced outside this codebase with Python's struct and hashlib. */
    private static final String GOLDEN =
            "0103"
                    + "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f"
                    + "00000001" + "02" + "a001" + "00f6"
                    + "f0f1f2f3f4f5f6f7f8f9fafbfcfdfeff"
                    + "404142434445464748494a4b4c4d4e4f505152535455565758595a5b5c5d5e5f"
                    + "01800000000000000000000000000010";
    private static final String GOLDEN_ID =
            "acd502aa3e12878b9eb2e14c5968feefc82a31c54542537d67c77485c092a314";

    @Test
    void matchesTheIndependentGoldenRecord() throws Exception {
        byte[] manifest = range(0x00, 32);
        byte[] nonce = range(0xF0, 16);
        byte[] parent = range(0x40, 32);
        byte[] bitmap = SampleEvent.used(0, 15, 124);

        Grant grant = Grant.create(manifest, 1, 2, 0xA001, 0x00F6, nonce, parent, bitmap);

        assertEquals(107, grant.encoded().length);
        assertEquals(GOLDEN, HexFormat.of().formatHex(grant.encoded()));
        assertEquals(GOLDEN_ID, HexFormat.of().formatHex(grant.id()));
    }

    @Test
    void readsEveryFieldBack() throws Exception {
        Grant grant = Grant.decode(HexFormat.of().parseHex(GOLDEN));

        assertArrayEquals(range(0x00, 32), grant.manifestDigest());
        assertEquals(1, grant.group());
        assertEquals(2, grant.hop());
        assertEquals(0xA001, grant.source());
        assertEquals(0x00F6, grant.destination());
        assertArrayEquals(range(0xF0, 16), grant.nonce());
        assertArrayEquals(range(0x40, 32), grant.parentId());
        assertArrayEquals(SampleEvent.used(0, 15, 124), grant.bitmap());
    }

    @Test
    void groupIsUnsigned() throws Exception {
        Grant grant = Grant.create(range(0, 32), 0xFFFFFFFFL, 1, 0, 0xFFFF,
                range(0, 16), new byte[32], new byte[16]);

        assertEquals(0xFFFFFFFFL, grant.group());
        assertEquals(0xFFFF, grant.destination());
    }

    @Test
    void rejectsInvalidFields() {
        assertRejected(Reason.BAD_VERSION, 0, 2);
        assertRejected(Reason.BAD_TYPE, 1, 1);
        assertRejected(Reason.BAD_HOP, 38, 0);
        assertRejected(Reason.BAD_HOP, 38, 3);
        // Bits 125, 126 and 127 do not belong to any ticket.
        assertRejected(Reason.BAD_PADDING, 106, 0x20);
        assertRejected(Reason.BAD_PADDING, 106, 0x40);
        assertRejected(Reason.BAD_PADDING, 106, 0x80);
    }

    private static void assertRejected(Reason reason, int offset, int value) {
        byte[] record = HexFormat.of().parseHex(GOLDEN);
        record[offset] = (byte) value;
        assertEquals(reason,
                assertThrows(ProtocolException.class, () -> Grant.decode(record)).reason());
    }

    private static byte[] range(int from, int size) {
        byte[] bytes = new byte[size];
        for (int i = 0; i < size; i++) {
            bytes[i] = (byte) (from + i);
        }
        return bytes;
    }
}
