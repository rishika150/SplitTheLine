package splittheline.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import splittheline.core.ProtocolException.Reason;

class WireProtocolTest {
    private final SampleEvent event = new SampleEvent();

    /** Literal values, because changing one would make existing signed records unreadable. */
    @Test
    void identifiersAreFixed() {
        assertEquals(0x01, WireProtocol.VERSION);
        assertEquals(0x01, WireProtocol.TICKET);
        assertEquals(0x02, WireProtocol.TRANSFER_REQUEST);
        assertEquals(0x03, WireProtocol.TRANSFER_GRANT);
        assertEquals(0x04, WireProtocol.ACKNOWLEDGEMENT_RECEIPT);
    }

    @Test
    void setupIdentifiersAreFixed() {
        assertEquals(0x10, WireProtocol.EVENT_MANIFEST);
        assertEquals(0x11, WireProtocol.EVENT_START);
        assertEquals(0x12, WireProtocol.FINAL_HEAD);
    }

    @Test
    void noTwoRecordsShareAnIdentifier() {
        assertEquals(7, IntStream.of(WireProtocol.TICKET, WireProtocol.TRANSFER_REQUEST,
                WireProtocol.TRANSFER_GRANT, WireProtocol.ACKNOWLEDGEMENT_RECEIPT,
                WireProtocol.EVENT_MANIFEST, WireProtocol.EVENT_START, WireProtocol.FINAL_HEAD)
                .distinct().count());
    }

    @Test
    void grantStartsWithItsVersionAndType() throws Exception {
        byte[] record = event.firstHop(SampleEvent.used()).encoded();

        assertArrayEquals(new byte[] {0x01, 0x03}, Arrays.copyOf(record, 2));
    }

    @Test
    void everyOtherVersionIsRejected() throws Exception {
        assertOnlyAccepted(0, WireProtocol.VERSION, Reason.BAD_VERSION);
    }

    @Test
    void everyOtherRecordTypeIsRejectedAsAGrant() throws Exception {
        assertOnlyAccepted(1, WireProtocol.TRANSFER_GRANT, Reason.BAD_TYPE);
    }

    private void assertOnlyAccepted(int offset, int accepted, Reason reason) throws Exception {
        byte[] record = event.firstHop(SampleEvent.used()).encoded();
        for (int value = 0; value <= 0xFF; value++) {
            record[offset] = (byte) value;
            if (value == accepted) {
                Grant.decode(record);
            } else {
                assertEquals(reason,
                        assertThrows(ProtocolException.class, () -> Grant.decode(record)).reason(),
                        "value " + value);
            }
        }
    }
}
