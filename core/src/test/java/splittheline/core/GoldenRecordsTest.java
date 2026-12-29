package splittheline.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.util.HexFormat;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import splittheline.core.JournalEntry.Kind;

/** Signed version 1 records from another implementation. They must stay readable as they are. */
class GoldenRecordsTest {
    private final Properties golden = new Properties();
    private EventManifest manifest;

    @BeforeEach
    void readTheManifest() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("golden-v1.properties")) {
            assertNotNull(in);
            golden.load(in);
        }
        SignedManifest signed = SignedManifest.decode(bytes("manifest"));
        signed.verify(EcdsaP256.decodePublicKey(bytes("issuer.public")));
        assertArrayEquals(bytes("manifest"), signed.encoded());
        manifest = signed.manifest();
    }

    @Test
    void manifest() throws Exception {
        assertArrayEquals(bytes("manifest.digest"), manifest.digest());
        assertEquals("CF7E BCF0 24B0 01A9 B335", Fingerprint.of(manifest));
        assertEquals(UUID.fromString("00112233-4455-6677-8899-aabbccddeeff"), manifest.eventId());
        assertEquals(251, manifest.ticketCount());
        assertEquals(2, manifest.maxTransfers());
        assertEquals(List.of(
                new TicketGroup(0, "Blue 01", 1, 1, 125),
                new TicketGroup(1, "Blue 02", 1, 126, 250),
                new TicketGroup(2, "Gr\u00fcn 03", 1, 251, 251)), manifest.groups());
        assertEquals(List.of(1, 5, 6), manifest.devices().stream().map(Device::id).toList());
        assertTrue(manifest.isSpare(5) && manifest.isSpare(6) && !manifest.isSpare(1));
        assertArrayEquals(bytes("issuer.public"), EcdsaP256.encodePublicKey(manifest.issuerKey()));
    }

    @Test
    void ticket() throws Exception {
        Ticket ticket = Ticket.decode(bytes("ticket.251"));

        ticket.verify(manifest);
        assertEquals(251, ticket.number());
        assertArrayEquals(bytes("ticket.251"), ticket.encoded());
        assertArrayEquals(bytes("ticket.251.id"), Ticket.idOf(manifest, 251));
    }

    @Test
    void request() throws Exception {
        TransferRequest request = TransferRequest.decode(bytes("request"));

        request.verify(manifest);
        assertEquals(1, request.group());
        assertEquals(1, request.source());
        assertEquals(5, request.recipient());
        assertArrayEquals(HexFormat.of().parseHex("a0a1a2a3a4a5a6a7a8a9aaabacadaeaf"),
                request.nonce());
        assertArrayEquals(bytes("request"), request.encoded());
        assertArrayEquals(bytes("request.id"), request.id());
    }

    @Test
    void grantChains() throws Exception {
        GrantChain one = GrantChain.decode(bytes("chain.one"));
        GrantChain two = GrantChain.decode(bytes("chain.two"));

        one.verifyFor(manifest, 5);
        two.verifyFor(manifest, 6);
        assertArrayEquals(bytes("chain.two"), two.encoded());
        assertArrayEquals(bytes("grant.two.id"), two.last().id());
        assertArrayEquals(SampleEvent.used(0, 19, 124), two.last().bitmap());
    }

    @Test
    void receipt() throws Exception {
        Receipt receipt = Receipt.decode(bytes("receipt"));

        receipt.verify(manifest);
        assertTrue(receipt.isFor(GrantChain.decode(bytes("chain.two")).last()));
        assertArrayEquals(bytes("receipt"), receipt.encoded());
    }

    @Test
    void startJournalAndFinalHead() throws Exception {
        EventStart start = EventStart.decode(bytes("start"));
        start.verify(manifest);

        JournalEntry first = JournalEntry.after(
                null, manifest, 1, Kind.ENROLLED, manifest.digest(), new byte[0]);
        JournalEntry second = JournalEntry.after(
                first, manifest, 1, Kind.OPENED, manifest.digest(), start.encoded());
        JournalEntry third = JournalEntry.after(second, manifest, 1, Kind.ADMITTED,
                Ticket.idOf(manifest, 126), new byte[] {0, 0, 0, 126});
        assertEquals(Bytes.of(bytes("journal.1.digest")), first.digest());
        assertEquals(Bytes.of(bytes("journal.2.digest")), second.digest());
        assertEquals(Bytes.of(bytes("journal.3.digest")), third.digest());

        FinalHead head = FinalHead.decode(bytes("final.head"));
        head.verify(manifest);
        assertEquals(1, head.device());
        assertEquals(3, head.sequence());
        assertEquals(third.digest(), head.digest());
        assertArrayEquals(bytes("final.head"), head.encoded());
    }

    private byte[] bytes(String name) {
        return HexFormat.of().parseHex(golden.getProperty(name));
    }
}
