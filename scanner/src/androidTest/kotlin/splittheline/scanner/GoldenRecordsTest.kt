package splittheline.scanner

import java.util.Properties
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import splittheline.core.EventStart
import splittheline.core.FinalHead
import splittheline.core.Fingerprint
import splittheline.core.GrantChain
import splittheline.core.ProtocolException
import splittheline.core.Receipt
import splittheline.core.SampleEvent
import splittheline.core.SignedManifest
import splittheline.core.Ticket
import splittheline.core.TransferRequest
import splittheline.evidence.EvidenceBatch
import splittheline.evidence.EvidenceFile

/** The same signed bytes that the JVM tests read, written with Python and OpenSSL, read by Android. */
class GoldenRecordsTest {
    private val golden = Properties().apply {
        checkNotNull(SampleEvent::class.java.getResourceAsStream("golden-v1.properties")).use(::load)
    }
    private val signed = SignedManifest.decode(bytes("manifest"))
    private val manifest = signed.manifest().also { signed.verify(it.issuerKey()) }

    @Test
    fun everyRecordIsReadVerifiedAndWrittenBackAlike() {
        assertArrayEquals(bytes("manifest"), signed.encoded())
        assertArrayEquals(bytes("manifest.digest"), manifest.digest())
        assertEquals("CF7E BCF0 24B0 01A9 B335", Fingerprint.of(manifest))
        assertEquals("Grün 03", manifest.groupOfTicket(251).label())

        val ticket = Ticket.decode(bytes("ticket.251")).apply { verify(manifest) }
        assertArrayEquals(bytes("ticket.251"), ticket.encoded())
        assertArrayEquals(bytes("ticket.251.id"), Ticket.idOf(manifest, 251))

        val request = TransferRequest.decode(bytes("request")).apply { verify(manifest) }
        assertArrayEquals(bytes("request"), request.encoded())
        assertArrayEquals(bytes("request.id"), request.id())

        GrantChain.decode(bytes("chain.one")).verifyFor(manifest, 5)
        val chain = GrantChain.decode(bytes("chain.two")).apply { verifyFor(manifest, 6) }
        assertArrayEquals(bytes("chain.two"), chain.encoded())
        assertArrayEquals(bytes("grant.two.id"), chain.last().id())
        assertArrayEquals(SampleEvent.used(0, 19, 124), chain.last().bitmap())

        val receipt = Receipt.decode(bytes("receipt")).apply { verify(manifest) }
        assertArrayEquals(bytes("receipt"), receipt.encoded())

        EventStart.decode(bytes("start")).verify(manifest)
        FinalHead.decode(bytes("final.head")).verify(manifest)
    }

    /** Android's provider has to refuse exactly what the JVM's refuses. */
    @Test
    fun anyChangedBitOfATicketIsRefused() {
        val ticket = bytes("ticket.251")
        for (bit in 0 until 8 * ticket.size) {
            val changed = ticket.clone()
            changed[bit / 8] = (changed[bit / 8].toInt() xor (1 shl bit % 8)).toByte()
            assertThrows("bit $bit", ProtocolException::class.java) {
                Ticket.decode(changed).verify(manifest)
            }
        }
    }

    /** The same for what phones hand in. */
    @Test
    fun evidenceOfAnotherImplementationIsRead() {
        val evidence = Properties().apply {
            checkNotNull(EvidenceBatch::class.java.getResourceAsStream("golden-evidence-v1.properties"))
                .use(::load)
        }
        val event = SignedManifest.decode(bytes("manifest", evidence)).manifest()
        val entries = EvidenceFile.read(bytes("file", evidence))
            .flatMap { EvidenceBatch.open(it, event).entries() }
        assertEquals(5, entries.size)
        for (entry in entries) {
            assertArrayEquals(
                bytes("journal.${entry.sequence()}.digest", evidence), entry.digest().toByteArray(),
            )
        }
    }

    private fun bytes(name: String, from: Properties = golden): ByteArray =
        from.getProperty(name).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
