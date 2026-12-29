package splittheline.evidence;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static splittheline.core.Venue.A;
import static splittheline.core.Venue.E;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import splittheline.core.EventManifest;
import splittheline.core.FinalHead;
import splittheline.core.JournalEntry;
import splittheline.core.JournalEntry.Kind;
import splittheline.core.ProtocolException;
import splittheline.core.Ticket;
import splittheline.core.Venue;
import splittheline.core.WireProtocol;
import splittheline.core.scanner.Outcome;
import splittheline.evidence.EvidenceException.Problem;

class EvidenceBatchTest {
    private final EventManifest manifest = Venue.northLawn().manifest();

    private List<JournalEntry> journal(int admissions) {
        List<JournalEntry> journal = new ArrayList<>();
        journal.add(JournalEntry.after(
                null, manifest, A, Kind.ENROLLED, manifest.digest(), new byte[0]));
        for (int ticket = 1; ticket <= admissions; ticket++) {
            journal.add(JournalEntry.after(journal.get(journal.size() - 1), manifest, A,
                    Kind.ADMITTED, Ticket.idOf(manifest, ticket),
                    ByteBuffer.allocate(4).putInt(ticket).array()));
        }
        return journal;
    }

    private static final List<RefusedScan> REFUSED = List.of(
            new RefusedScan(1, 3, RefusedScan.Reason.ALREADY_ADMITTED, Optional.of(2L)),
            new RefusedScan(2, 3, RefusedScan.Reason.INVALID_TICKET, Optional.empty()));

    @Test
    void aBatchComesBackAsItWas() throws Exception {
        List<JournalEntry> journal = journal(5);
        FinalHead head = FinalHead.create(manifest, A, journal.get(5), Venue.signer(A));
        byte[] sent = EvidenceBatch.create(manifest, A, journal, REFUSED, Optional.of(head),
                Venue.signer(A)).encoded();

        EvidenceBatch received = EvidenceBatch.open(sent, manifest);

        assertEquals(journal, received.entries());
        assertEquals(REFUSED, received.refusals());
        assertEquals(6, received.finalHead().orElseThrow().sequence());
        assertEquals(A, received.device());
        assertArrayEquals(sent, received.encoded());
    }

    @Test
    void aLongJournalIsSplitAndFitsTogetherAgain() throws Exception {
        List<JournalEntry> journal = journal(250);
        List<EvidenceBatch> batches = EvidenceBatch.split(
                manifest, A, journal, REFUSED, Optional.empty(), Venue.signer(A));
        List<JournalEntry> received = new ArrayList<>();
        for (byte[] batch : EvidenceFile.read(EvidenceFile.write(batches))) {
            received.addAll(EvidenceBatch.open(batch, manifest).entries());
        }

        assertEquals(List.of(100, 100, 51),
                batches.stream().map(batch -> batch.entries().size()).toList());
        assertEquals(journal, received);
    }

    @Test
    void aPhoneWithNothingToTellCanSaySo() throws Exception {
        List<EvidenceBatch> batches = EvidenceBatch.split(
                manifest, A, List.of(), List.of(), Optional.empty(), Venue.signer(A));
        assertEquals(1, batches.size());
        assertEquals(List.of(), EvidenceBatch.open(batches.get(0).encoded(), manifest).entries());
    }

    /** Every bit is covered by the signature or by the checks before it. */
    @Test
    void anyChangeIsNoticed() throws Exception {
        byte[] sent = EvidenceBatch.create(manifest, A, journal(2), REFUSED, Optional.empty(),
                Venue.signer(A)).encoded();
        for (int bit = 0; bit < 8 * sent.length; bit++) {
            byte[] changed = sent.clone();
            changed[bit / 8] ^= (byte) (1 << bit % 8);
            assertThrows(EvidenceException.class, () -> EvidenceBatch.open(changed, manifest),
                    "bit " + bit);
        }
        for (int size = 0; size < sent.length; size++) {
            byte[] cut = Arrays.copyOf(sent, size);
            assertThrows(EvidenceException.class, () -> EvidenceBatch.open(cut, manifest));
        }
        assertProblem(Problem.MALFORMED, Arrays.copyOf(sent, sent.length + 1), manifest);
    }

    @Test
    void onlyThePhoneItselfCanSpeakForItself() throws Exception {
        byte[] forged = EvidenceBatch.create(manifest, A, journal(2), List.of(), Optional.empty(),
                Venue.signer(E)).encoded();
        assertProblem(Problem.BAD_SIGNATURE, forged, manifest);
        assertProblem(Problem.WRONG_EVENT, forged, Venue.northLawn().manifest());
    }

    @Test
    void entriesMustFollowEachOther() {
        List<JournalEntry> journal = journal(4);
        assertThrows(IllegalArgumentException.class, () -> EvidenceBatch.create(manifest, A,
                List.of(journal.get(1), journal.get(3)), List.of(), Optional.empty(),
                Venue.signer(A)));
    }

    /** The same keys sign both, so nothing that is signed here may be readable as a record there. */
    @Test
    void evidenceIsNoRecordOfTheProtocol() throws Exception {
        byte[] batch = EvidenceBatch.create(manifest, A, journal(1), List.of(), Optional.empty(),
                Venue.signer(A)).encoded();
        assertNotEquals(WireProtocol.VERSION, batch[0]);
        assertThrows(ProtocolException.class, () -> FinalHead.decode(batch));
        assertThrows(ProtocolException.class, () -> Ticket.decode(batch));
    }

    @Test
    void aFileThatWasCutShortIsRefused() throws Exception {
        byte[] file = EvidenceFile.write(EvidenceBatch.split(
                manifest, A, journal(3), List.of(), Optional.empty(), Venue.signer(A)));
        for (int size = 0; size < file.length; size++) {
            byte[] cut = Arrays.copyOf(file, size);
            if (size == 5) {
                assertEquals(List.of(), EvidenceFile.read(cut));
            } else {
                assertThrows(EvidenceException.class, () -> EvidenceFile.read(cut));
            }
        }
        assertThrows(EvidenceException.class, () -> EvidenceFile.read("a picture".getBytes()));
    }

    @Test
    void aProofIsForOneChallengeAndOnePurpose() throws Exception {
        byte[] challenge = new byte[DeviceProof.CHALLENGE_SIZE];
        byte[] content = DeviceProof.request("POST", "/v1/events/x/evidence", new byte[] {1, 2});
        byte[] proof = DeviceProof.sign(
                DeviceProof.Purpose.REQUEST, challenge, content, Venue.signer(A));
        DeviceProof.verify(
                DeviceProof.Purpose.REQUEST, challenge, content, Venue.keyOf(A), proof);

        byte[] other = challenge.clone();
        other[0] = 1;
        assertUnproven(DeviceProof.Purpose.REQUEST, other, content, A, proof);
        assertUnproven(DeviceProof.Purpose.PAIRING, challenge, content, A, proof);
        assertUnproven(DeviceProof.Purpose.REQUEST, challenge, content, E, proof);
        assertUnproven(DeviceProof.Purpose.REQUEST, challenge,
                DeviceProof.request("POST", "/v1/events/x/evidence", new byte[] {1, 3}), A, proof);
    }

    /** Every refusal of a ticket can be written down, and nothing else. */
    @Test
    void reasonsHaveTheNamesOfTheEngine() {
        for (RefusedScan.Reason reason : RefusedScan.Reason.values()) {
            assertNotEquals(Outcome.Kind.DONE, Outcome.valueOf(reason.name()).kind());
        }
        assertTrue(RefusedScan.Reason.values().length == 10);
    }

    private static void assertUnproven(DeviceProof.Purpose purpose, byte[] challenge,
            byte[] content, int device, byte[] proof) {
        assertThrows(EvidenceException.class, () -> DeviceProof.verify(
                purpose, challenge, content, Venue.keyOf(device), proof));
    }

    private static void assertProblem(Problem problem, byte[] batch, EventManifest manifest) {
        assertEquals(problem, assertThrows(EvidenceException.class,
                () -> EvidenceBatch.open(batch, manifest)).problem());
    }
}
