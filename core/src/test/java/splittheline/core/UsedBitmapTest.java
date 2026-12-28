package splittheline.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import splittheline.core.ProtocolException.Reason;

class UsedBitmapTest {
    @Test
    void bitZeroIsTheLeastSignificantBitOfTheFirstByte() {
        assertEquals(1, UsedBitmap.empty().with(0).toByteArray()[0]);
        assertEquals((byte) 0x80, UsedBitmap.empty().with(7).toByteArray()[0]);
        assertEquals(1, UsedBitmap.empty().with(8).toByteArray()[1]);
        assertEquals(0x10, UsedBitmap.empty().with(124).toByteArray()[15]);
    }

    @Test
    void everyPositionIsIndependent() {
        UsedBitmap all = UsedBitmap.empty();
        for (int position = 0; position < 125; position++) {
            assertFalse(all.isUsed(position));
            all = all.with(position);
            assertTrue(all.isUsed(position));
            assertEquals(position + 1, all.count());
        }
        assertEquals("ffffffffffffffffffffffffffffff1f", all.toString());
    }

    @Test
    void settingABitLeavesTheOriginalAlone() {
        UsedBitmap before = UsedBitmap.empty().with(3);
        UsedBitmap after = before.with(4);

        assertFalse(before.isUsed(4));
        assertTrue(after.isUsed(3) && after.isUsed(4));
        assertThrows(IllegalArgumentException.class, () -> after.with(4));
    }

    @Test
    void arraysAreCopiedInAndOut() throws Exception {
        byte[] given = new byte[16];
        UsedBitmap bitmap = UsedBitmap.of(given);
        given[0] = 1;
        bitmap.toByteArray()[0] = 1;

        assertEquals(UsedBitmap.empty(), bitmap);
        assertArrayEquals(new byte[16], bitmap.toByteArray());
    }

    @Test
    void positionsOutsideAGroupAreRefused() {
        for (int position : new int[] {-1, 125, 127, 128}) {
            assertThrows(IllegalArgumentException.class, () -> UsedBitmap.empty().isUsed(position));
            assertThrows(IllegalArgumentException.class, () -> UsedBitmap.empty().with(position));
        }
    }

    @Test
    void paddingAndLengthAreChecked() {
        for (int bit = 125; bit < 128; bit++) {
            byte[] padded = SampleEvent.used(bit);
            assertEquals(Reason.BAD_PADDING, assertThrows(
                    ProtocolException.class, () -> UsedBitmap.of(padded)).reason());
        }
        for (int size : new int[] {0, 15, 17}) {
            assertEquals(Reason.BAD_LENGTH, assertThrows(
                    ProtocolException.class, () -> UsedBitmap.of(new byte[size])).reason());
        }
    }

    @Test
    void aShortGroupHasMorePadding() {
        assertTrue(UsedBitmap.empty().with(0).fits(1));
        assertFalse(UsedBitmap.empty().with(1).fits(1));
        assertTrue(UsedBitmap.empty().with(124).fits(125));
    }
}
