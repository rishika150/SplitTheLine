package splittheline.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import splittheline.core.Bytes
import splittheline.scanner.camera.CodeGate

class CodeGateTest {
    private var time = 10_000L
    private val gate = CodeGate { time }
    private val ticket = Bytes.of(byteArrayOf(1))
    private val other = Bytes.of(byteArrayOf(2))

    /** Ten pictures a second. Returns every code that a decision was asked for. */
    private fun see(code: Bytes?, millis: Long): List<Bytes> = (1..millis / 100).mapNotNull {
        time += 100
        gate.onPicture(code)
    }

    private fun answer(code: Bytes, mustBeDismissed: Boolean = false) {
        assertEquals(listOf(code), see(code, 100))
        gate.answered(mustBeDismissed)
    }

    @Test
    fun aTicketThatStaysInViewIsDecidedOnce() {
        answer(ticket)
        assertEquals(emptyList<Bytes>(), see(ticket, 60_000))
        assertTrue(gate.isAnswered)
    }

    @Test
    fun nothingIsReadWhileADecisionIsBeingMade() {
        assertEquals(listOf(ticket), see(ticket, 1_000))
        assertEquals(emptyList<Bytes>(), see(other, 1_000))
        assertEquals(emptyList<Bytes>(), see(null, 5_000))
    }

    @Test
    fun missingSinglePicturesDoesNotScanAgain() {
        answer(ticket)
        repeat(20) {
            assertEquals(emptyList<Bytes>(), see(null, CodeGate.GONE_MILLIS - 100))
            assertEquals(emptyList<Bytes>(), see(ticket, 100))
        }
    }

    /** Somebody right behind with a copy must not walk through on the same green screen. */
    @Test
    fun aCopyIsScannedOnceTheFirstTicketIsGone() {
        answer(ticket)
        assertEquals(emptyList<Bytes>(), see(null, CodeGate.SHOWN_MILLIS + 100))
        assertFalse(gate.isAnswered)
        assertEquals(listOf(ticket), see(ticket, 100))
    }

    @Test
    fun anAnswerStaysForAWhileHoweverFastTheTicketIsGone() {
        answer(ticket)
        see(null, CodeGate.SHOWN_MILLIS - 100)
        assertTrue(gate.isAnswered)
        see(null, 200)
        assertFalse(gate.isAnswered)
    }

    @Test
    fun anotherTicketDoesNotReplaceAnAnswer() {
        answer(ticket)
        assertEquals(emptyList<Bytes>(), see(other, 10_000))
        assertTrue(gate.isAnswered)
    }

    @Test
    fun afterDismissingTheSameCodeHasToLeaveFirst() {
        answer(ticket)
        see(ticket, 2_000)
        gate.dismiss()
        assertTrue(gate.waitsForRemoval)
        assertEquals(emptyList<Bytes>(), see(ticket, 10_000))
        see(null, 1_000)
        assertFalse(gate.waitsForRemoval)
        assertEquals(listOf(ticket), see(ticket, 100))
    }

    @Test
    fun afterDismissingAnotherCodeIsReadAtOnce() {
        answer(ticket)
        see(ticket, 500)
        gate.dismiss()
        assertEquals(listOf(other), see(other, 100))
    }

    @Test
    fun whatNeedsAttentionStaysUntilItIsDismissed() {
        answer(ticket, mustBeDismissed = true)
        see(null, 600_000)
        assertTrue(gate.isAnswered)
        gate.dismiss()
        assertFalse(gate.isAnswered || gate.waitsForRemoval)
        assertNull(gate.onPicture(null))
    }

    /** The opening code was accepted, and is still there when the door opens. It is not a ticket. */
    @Test
    fun aCodeFromThePageBeforeIsNotReadAgainUntilItIsGone() {
        val next = CodeGate(ticket) { time }
        assertFalse(next.waitsForRemoval)
        repeat(50) {
            time += 100
            assertNull(next.onPicture(ticket))
            assertTrue(next.waitsForRemoval)
        }
        repeat(10) {
            time += 100
            assertNull(next.onPicture(null))
        }
        assertFalse(next.waitsForRemoval)
        assertEquals(ticket, next.onPicture(ticket))
    }

    /** Otherwise a copy that is shown after the page has changed would be ignored without a word. */
    @Test
    fun aCodeThatHasGoneIsForgotten() {
        answer(ticket)
        assertEquals(ticket, gate.code)
        see(null, 3_000)
        assertNull(gate.code)

        answer(ticket)
        gate.dismiss()
        assertEquals(ticket, gate.code)
        see(null, 1_000)
        assertNull(gate.code)

        answer(ticket, mustBeDismissed = true)
        see(null, 1_000)
        gate.dismiss()
        assertNull(gate.code)
    }

    @Test
    fun anotherCodeOnTheNextPageIsReadAtOnce() {
        val next = CodeGate(ticket) { time }
        assertNull(next.onPicture(null))
        assertEquals(other, next.onPicture(other))
    }

    @Test
    fun dismissingWithoutAnAnswerChangesNothing() {
        gate.dismiss()
        assertEquals(listOf(ticket), see(ticket, 100))
        gate.dismiss()
        assertEquals(emptyList<Bytes>(), see(ticket, 1_000))
    }
}
