package splittheline.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static splittheline.core.Venue.A;
import static splittheline.core.Venue.B;
import static splittheline.core.Venue.BLUE_02;
import static splittheline.core.Venue.E;
import static splittheline.core.Venue.F;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import splittheline.core.JournalEntry.Kind;
import splittheline.core.ProtocolException.Reason;

class SignedRecordsTest {
    private static final byte[] NONCE = new byte[16];

    private final Venue venue = Venue.northLawn();
    private final EventManifest manifest = venue.manifest();

    private interface Check {
        void accept(byte[] envelope) throws ProtocolException;
    }

    /** Decodes and verifies, as a device does. */
    private Map<String, Check> checks() {
        Map<String, Check> checks = new LinkedHashMap<>();
        checks.put("ticket", bytes -> Ticket.decode(bytes).verify(manifest));
        checks.put("request", bytes -> TransferRequest.decode(bytes).verify(manifest));
        checks.put("chain", bytes -> GrantChain.decode(bytes).verifyFor(manifest, E));
        checks.put("receipt", bytes -> Receipt.decode(bytes).verify(manifest));
        checks.put("manifest", bytes -> SignedManifest.decode(bytes).verify(Venue.issuerKey()));
        checks.put("start", bytes -> EventStart.decode(bytes).verify(manifest));
        checks.put("final head", bytes -> FinalHead.decode(bytes).verify(manifest));
        return checks;
    }

    private Map<String, byte[]> records() throws Exception {
        SignedGrant grant = grant(BLUE_02, 1, A, E, new byte[32], new byte[16]);
        JournalEntry entry = JournalEntry.after(
                null, manifest, A, Kind.ENROLLED, manifest.digest(), new byte[0]);
        Map<String, byte[]> records = new LinkedHashMap<>();
        records.put("ticket", venue.ticket(145).toByteArray());
        records.put("request", request(BLUE_02, A, E, E).encoded());
        records.put("chain", GrantChain.of(grant).encoded());
        records.put("receipt", Receipt.create(grant.grant(), Venue.signer(E)).encoded());
        records.put("manifest", venue.signedManifest().toByteArray());
        records.put("start", venue.start().toByteArray());
        records.put("final head", FinalHead.create(manifest, A, entry, Venue.signer(A)).encoded());
        return records;
    }

    @Test
    void eachRecordStartsWithItsOwnIdentifier() throws Exception {
        Map<String, Integer> types = Map.of("ticket", 0x01, "request", 0x02, "chain", 0x03,
                "receipt", 0x04, "manifest", 0x10, "start", 0x11, "final head", 0x12);
        for (Map.Entry<String, byte[]> record : records().entrySet()) {
            // A chain starts with its count.
            int at = record.getKey().equals("chain") ? 1 : 0;
            assertEquals(0x01, record.getValue()[at], record.getKey());
            assertEquals(types.get(record.getKey()).intValue(), record.getValue()[at + 1],
                    record.getKey());
        }
    }

    /** No other value of the type byte is let through, whether it is in use or not. */
    @Test
    void unexpectedTypesAreRejected() throws Exception {
        for (Map.Entry<String, byte[]> record : records().entrySet()) {
            int at = record.getKey().equals("chain") ? 2 : 1;
            byte[] changed = record.getValue().clone();
            int own = changed[at];
            for (int type = 0; type <= 0xFF; type++) {
                changed[at] = (byte) type;
                if (type != own) {
                    assertReason(Reason.BAD_TYPE,
                            () -> checks().get(record.getKey()).accept(changed));
                }
            }
        }
    }

    @Test
    void eachRecordIsAcceptedOnlyAsItself() throws Throwable {
        for (Map.Entry<String, byte[]> record : records().entrySet()) {
            for (Map.Entry<String, Check> check : checks().entrySet()) {
                Executable action = () -> check.getValue().accept(record.getValue());
                if (record.getKey().equals(check.getKey())) {
                    action.execute();
                } else {
                    assertThrows(ProtocolException.class, action,
                            record.getKey() + " read as " + check.getKey());
                }
            }
        }
    }

    /** Changing the type byte does not help, because the signature covers it. */
    @Test
    void aRelabelledRecordFailsItsSignature() throws Exception {
        byte[] start = records().get("start");
        byte[] relabelled = Arrays.copyOf(start, 38 + start.length - 34);
        System.arraycopy(new byte[] {0, 0, 0, 1}, 0, relabelled, 34, 4);
        System.arraycopy(start, 34, relabelled, 38, start.length - 34);
        relabelled[1] = WireProtocol.TICKET;

        assertReason(Reason.BAD_SIGNATURE, () -> Ticket.decode(relabelled).verify(manifest));
    }

    @Test
    void everyChangedByteTruncationAndExtensionIsRejected() throws Exception {
        for (Map.Entry<String, byte[]> record : records().entrySet()) {
            Check check = checks().get(record.getKey());
            byte[] valid = record.getValue();
            for (int i = 0; i < valid.length; i++) {
                byte[] changed = valid.clone();
                changed[i] ^= 0x01;
                byte[] truncated = Arrays.copyOf(valid, i);
                String where = record.getKey() + " at " + i;
                assertThrows(ProtocolException.class, () -> check.accept(changed), where);
                assertThrows(ProtocolException.class, () -> check.accept(truncated), where);
            }
            assertThrows(ProtocolException.class,
                    () -> check.accept(Arrays.copyOf(valid, valid.length + 1)), record.getKey());
        }
    }

    @Test
    void unknownVersionsAreRejected() throws Exception {
        for (Map.Entry<String, byte[]> record : records().entrySet()) {
            byte[] later = record.getValue().clone();
            later[record.getKey().equals("chain") ? 1 : 0] = 2;
            assertReason(Reason.BAD_VERSION, () -> checks().get(record.getKey()).accept(later));
        }
    }

    @Test
    void recordsOfAnotherEventAreRejected() throws Exception {
        EventManifest other = Venue.northLawn().manifest();
        Map<String, byte[]> records = records();

        assertReason(Reason.WRONG_MANIFEST, () -> Ticket.decode(records.get("ticket")).verify(other));
        assertReason(Reason.WRONG_MANIFEST,
                () -> TransferRequest.decode(records.get("request")).verify(other));
        assertReason(Reason.WRONG_MANIFEST,
                () -> GrantChain.decode(records.get("chain")).verifyFor(other, E));
        assertReason(Reason.WRONG_MANIFEST,
                () -> Receipt.decode(records.get("receipt")).verify(other));
        assertReason(Reason.WRONG_MANIFEST,
                () -> EventStart.decode(records.get("start")).verify(other));
        assertReason(Reason.WRONG_MANIFEST,
                () -> FinalHead.decode(records.get("final head")).verify(other));
    }

    @Test
    void onlyTheIssuerCanIssueTickets() throws Exception {
        Ticket forged = Ticket.issue(manifest, 145, Venue.signer(A));

        assertReason(Reason.BAD_SIGNATURE, () -> forged.verify(manifest));
    }

    @Test
    void ticketNumbersMustBelongToTheEvent() throws Exception {
        for (long number : new long[] {1, 1_000}) {
            Ticket.decode(venue.ticket(number).toByteArray()).verify(manifest);
        }
        for (long number : new long[] {0, 1_001}) {
            assertThrows(IllegalArgumentException.class,
                    () -> Ticket.issue(manifest, number, Venue.issuer()));
        }
        // Even if the issuer's key has signed it.
        byte[] record = java.nio.ByteBuffer.allocate(38).put((byte) 1).put((byte) 1)
                .put(manifest.digest()).putInt(1_001).array();
        byte[] signed = SignedRecord.sign(record, Venue.issuer()).encoded();
        assertReason(Reason.BAD_TICKET_NUMBER, () -> Ticket.decode(signed).verify(manifest));
    }

    @Test
    void requestsMustComeFromAnEligibleSpare() throws Exception {
        request(BLUE_02, A, E, E).verify(manifest);
        request(BLUE_02, F, E, E).verify(manifest);

        assertReason(Reason.BAD_SIGNATURE, () -> request(BLUE_02, A, E, F).verify(manifest));
        assertReason(Reason.INELIGIBLE_DEVICE, () -> request(BLUE_02, A, B, B).verify(manifest));
        assertReason(Reason.UNKNOWN_DEVICE, () -> request(BLUE_02, A, 9, E).verify(manifest));
        assertReason(Reason.WRONG_SOURCE, () -> request(BLUE_02, B, E, E).verify(manifest));
        assertReason(Reason.WRONG_GROUP, () -> request(8, A, E, E).verify(manifest));
        assertReason(Reason.REPEATED_HOLDER, () -> request(BLUE_02, E, E, E));
    }

    @Test
    void aReceiptIsForOneGrantAndOneRecipient() throws Exception {
        Grant grant = grant(BLUE_02, 1, A, E, new byte[32], new byte[16]).grant();
        Grant other = grant(BLUE_02, 1, A, E, new byte[32], SampleEvent.used(1)).grant();
        Receipt receipt = Receipt.create(grant, Venue.signer(E));

        assertTrue(receipt.isFor(grant));
        assertFalse(receipt.isFor(other));
        Receipt forged = Receipt.create(grant, Venue.signer(F));
        assertReason(Reason.BAD_SIGNATURE, () -> forged.verify(manifest));
    }

    @Test
    void signingAgainKeepsTheIdentity() throws Exception {
        TransferRequest first = request(BLUE_02, A, E, E);
        TransferRequest second = request(BLUE_02, A, E, E);

        assertFalse(Arrays.equals(first.encoded(), second.encoded()));
        assertArrayEquals(first.id(), second.id());
    }

    @Test
    void aChainIsCheckedAgainstTheWholeManifest() throws Exception {
        byte[] none = new byte[32];
        SignedGrant first = grant(BLUE_02, 1, A, E, none, SampleEvent.used(19));
        SignedGrant second = grant(BLUE_02, 2, E, F, first.grant().id(), SampleEvent.used(19, 20));
        GrantChain.of(first).verifyFor(manifest, E);
        GrantChain.of(first).then(second).verifyFor(manifest, F);

        assertReason(Reason.WRONG_RECIPIENT, () -> GrantChain.of(first).verifyFor(manifest, F));
        assertReason(Reason.WRONG_RECIPIENT,
                () -> GrantChain.of(first, second).verifyFor(manifest, E));
        assertReason(Reason.WRONG_GROUP, () -> GrantChain.of(
                grant(8, 1, A, E, none, new byte[16])).verifyFor(manifest, E));
        assertReason(Reason.WRONG_SOURCE, () -> GrantChain.of(
                grant(BLUE_02, 1, B, E, none, new byte[16])).verifyFor(manifest, E));
        assertReason(Reason.INELIGIBLE_DEVICE, () -> GrantChain.of(
                grant(BLUE_02, 1, A, B, none, new byte[16])).verifyFor(manifest, B));
        assertReason(Reason.BAD_COUNT, () -> GrantChain.of(first, second).then(first));
    }

    @Test
    void aChainObeysTheEventsOwnTransferLimit() throws Exception {
        for (int limit = 0; limit <= 2; limit++) {
            Venue limited = new Venue(UUID.randomUUID(), 1_000, 4, 2, limit);
            SignedGrant first = grant(limited, BLUE_02, 1, A, E, new byte[32], new byte[16]);
            SignedGrant second =
                    grant(limited, BLUE_02, 2, E, F, first.grant().id(), new byte[16]);
            verifiesIf(limit >= 1, GrantChain.of(first), limited, E);
            verifiesIf(limit >= 2, GrantChain.of(first, second), limited, F);
        }
    }

    private static void verifiesIf(boolean allowed, GrantChain chain, Venue venue, int recipient)
            throws ProtocolException {
        if (allowed) {
            chain.verifyFor(venue.manifest(), recipient);
        } else {
            assertReason(Reason.BAD_HOP, () -> chain.verifyFor(venue.manifest(), recipient));
        }
    }

    @Test
    void aShortLastGroupHasNoBitsBeyondItsTickets() throws Exception {
        Venue shortened = new Venue(UUID.randomUUID(), 127, 1, 5, 2);
        GrantChain.of(grant(shortened, 1, 1, A, E, new byte[32], SampleEvent.used(0, 1)))
                .verifyFor(shortened.manifest(), E);

        assertReason(Reason.BAD_PADDING, () -> GrantChain.of(
                grant(shortened, 1, 1, A, E, new byte[32], SampleEvent.used(2)))
                .verifyFor(shortened.manifest(), E));
    }

    @Test
    void journalEntriesCannotBeChangedOrReordered() {
        JournalEntry first = JournalEntry.after(
                null, manifest, A, Kind.ENROLLED, manifest.digest(), new byte[0]);
        JournalEntry second = JournalEntry.after(
                first, manifest, A, Kind.OPENED, manifest.digest(), new byte[] {1});

        assertTrue(first.follows(null, manifest, A));
        assertTrue(second.follows(first, manifest, A));
        assertFalse(second.follows(null, manifest, A));
        assertFalse(second.follows(first, manifest, B));
        assertFalse(second.follows(first, Venue.northLawn().manifest(), A));
        assertFalse(new JournalEntry(2, first.digest(), Kind.OPENED, second.operationId(),
                Bytes.of(new byte[] {2}), second.digest()).follows(first, manifest, A));
        assertFalse(new JournalEntry(3, first.digest(), Kind.OPENED, second.operationId(),
                second.body(), second.digest()).follows(first, manifest, A));
        assertNotEquals(first.digest(), JournalEntry.after(
                null, manifest, B, Kind.ENROLLED, manifest.digest(), new byte[0]).digest());
    }

    @Test
    void longBytesAreNotPrinted() {
        assertEquals("00ff10", Bytes.of(new byte[] {0, (byte) 0xFF, 0x10}).toString());
        assertTrue(venue.ticket(145).toString().matches("\\[\\d+ bytes]"));
    }

    private TransferRequest request(long group, int source, int recipient, int signer)
            throws Exception {
        return TransferRequest.create(
                manifest, group, source, recipient, NONCE, Venue.signer(signer));
    }

    private SignedGrant grant(
            long group, int hop, int source, int destination, byte[] parent, byte[] used)
            throws Exception {
        return grant(venue, group, hop, source, destination, parent, used);
    }

    private static SignedGrant grant(
            Venue venue, long group, int hop, int source, int destination, byte[] parent,
            byte[] used) throws Exception {
        return SignedGrant.sign(Grant.create(venue.manifest().digest(), group, hop, source,
                destination, NONCE, parent, used), Venue.signer(source));
    }

    private static void assertReason(Reason reason, Executable action) {
        assertEquals(reason, assertThrows(ProtocolException.class, action).reason());
    }
}
