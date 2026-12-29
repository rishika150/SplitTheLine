package splittheline.scanner

import java.util.Optional
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import splittheline.core.Bytes
import splittheline.core.ProtocolException.Reason
import splittheline.core.TicketGroup
import splittheline.core.Venue
import splittheline.core.scanner.Decision
import splittheline.core.scanner.LocalSnapshot
import splittheline.core.scanner.LocalSnapshot.GroupView
import splittheline.core.scanner.LocalSnapshot.Status
import splittheline.core.scanner.Outcome
import splittheline.core.scanner.Phase
import splittheline.scanner.text.Instruction
import splittheline.scanner.text.Kind
import splittheline.scanner.text.describe
import splittheline.scanner.text.instructionFor
import splittheline.scanner.text.nameOf
import splittheline.scanner.text.receiptHint
import splittheline.scanner.text.refusal

class WordsTest {
    private val lane = Venue.northLawn().manifest().group(Venue.BLUE_02)

    /** Everything that the engine can answer to a ticket. */
    private val answers = mapOf(
        Outcome.ADMITTED to Kind.ADMIT,
        Outcome.ALREADY_ADMITTED to Kind.USED,
        Outcome.WRONG_GROUP to Kind.ELSEWHERE,
        Outcome.TRANSFER_PENDING to Kind.ELSEWHERE,
        Outcome.AUTHORITY_TRANSFERRED to Kind.ELSEWHERE,
        Outcome.INVALID_TICKET to Kind.UNVERIFIED,
        Outcome.WRONG_EVENT to Kind.UNVERIFIED,
        Outcome.EVENT_NOT_OPEN to Kind.STOP,
        Outcome.EVENT_CLOSED to Kind.STOP,
        Outcome.STORAGE_FAILURE to Kind.STOP,
        Outcome.OUTCOME_UNCERTAIN to Kind.STOP,
    )

    @Test
    fun onlyACommittedAdmissionSaysAdmit() {
        for ((outcome, kind) in answers) {
            val said = say(outcome)
            assertEquals(outcome.name, kind, said.kind)
            if (outcome == Outcome.ADMITTED) {
                assertEquals("Admit", said.headline)
                assertEquals(145L, said.ticket)
            } else {
                assertTrue("$outcome: ${said.detail}", said.detail.startsWith("Do not admit"))
                assertFalse(outcome.name, said.headline.contains("admit", ignoreCase = true))
            }
        }
    }

    @Test
    fun noOtherOutcomeIsEverShownAsAnAnswerToATicket() {
        for (outcome in Outcome.entries - answers.keys) {
            assertTrue(outcome.name, runCatching { say(outcome) }.isFailure)
        }
    }

    /** The sign is what people can see. Where the lane is now, this phone cannot know. */
    @Test
    fun peopleAreSentToTheSignAndNeverToAPhone() {
        for (status in listOf(null, Status.SENT_UNCONFIRMED, Status.SENT_CONFIRMED)) {
            val said = say(Outcome.TRANSFER_PENDING, status)
            assertEquals("Go to Blue\u00a002", said.headline)
            assertTrue(said.detail.contains("Blue\u00a002 sign"))
        }
        assertEquals("Blue\u00a002 is not here yet", say(Outcome.TRANSFER_PENDING, Status.REQUESTED).headline)
    }

    @Test
    fun aTicketThatIsNotGenuineIsNotGivenANumber() {
        val decision = Decision(
            Outcome.INVALID_TICKET, Optional.empty(), Optional.empty(), Optional.empty(),
            Optional.of(Reason.BAD_SIGNATURE),
        )
        assertNull(instructionFor(decision, view(null)).ticket)
    }

    @Test
    fun everyRefusalAndProblemIsASentence() {
        val said = Outcome.entries.map { refusal(it) } +
            Reason.entries.map { refusal(Outcome.INVALID_MESSAGE, it) } + Problem.entries.map(::describe)
        for (sentence in said) {
            assertTrue(sentence, sentence.endsWith(".") && sentence.first().isUpperCase())
            assertFalse(sentence, sentence.contains('_') || sentence.contains("null"))
        }
    }

    /** The page of a lane that was given away once said that one could start admitting. */
    @Test
    fun onlyAnActiveLaneInvitesToAdmit() {
        for (status in Status.entries) {
            val invites = receiptHint(status, "A").contains("start admitting")
            assertEquals(status.name, status == Status.ACTIVE, invites)
        }
    }

    @Test
    fun phonesAreCalledByTheirLetter() {
        assertEquals(listOf("A", "E", "Z", "27"), listOf(1, 5, 26, 27).map(::nameOf))
    }

    private fun say(outcome: Outcome, status: Status? = Status.ACTIVE): Instruction = instructionFor(
        Decision(outcome, Optional.of(145L), Optional.of(lane), Optional.empty(), Optional.empty()),
        view(status),
    )

    private fun view(status: Status?) = LocalSnapshot(
        UUID.randomUUID(), Venue.A, Phase.OPEN,
        listOfNotNull(status?.let { GroupView(lane as TicketGroup, it, Optional.empty(), emptyList()) }),
        Optional.empty(), 1, Bytes.of(ByteArray(32)), Optional.empty(),
    )
}
