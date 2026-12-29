package splittheline.scanner

import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import splittheline.core.Bytes
import splittheline.core.Venue
import splittheline.core.Venue.BLUE_02
import splittheline.core.scanner.LocalSnapshot.Message.Type
import splittheline.core.scanner.LocalSnapshot.Status

/**
 * The events of docs/phone-trial.md, step by step, with what a volunteer reads. It shows that the guide can be carried
 * out and what has to be expected. It says nothing about cameras or real phones, because no picture is taken here.
 */
class PhoneTrialTest {
    private val phones = mutableListOf<DeskPhone>()

    /** One scanner, called A, which has every lane, and one or two spares, called B and C. */
    private fun event(tickets: Long, spares: Int): Venue {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for (name in listOf("A", "B", "C").take(1 + spares)) {
            phones += DeskPhone(context, "trial-$name").apply {
                erase()
                start()
            }
        }
        val venue = Venue(UUID.randomUUID(), tickets, 1, spares, 2) { id -> phones[id - 1].key().public }
        phones.forEach { it.join(venue.signedManifest(), venue.start()) }
        return venue
    }

    @After
    fun forget() = phones.forEach {
        it.close()
        it.erase()
    }

    @Test
    fun twoPhones() {
        val event = event(tickets = 500, spares = 1)
        val (a, b) = phones
        assertEquals("Admit 145", a.ticket(event.ticket(145)))
        assertEquals("Already used 145", a.ticket(event.ticket(145)))
        assertEquals("Go to Blue 02 145", b.ticket(event.ticket(145)))

        val grant = release(a, ask(b, BLUE_02, A), BLUE_02, used = 1, movesLeft = 1)
        // Nobody admits as long as the code has not been read.
        assertEquals("Go to Blue 02 146", a.ticket(event.ticket(146)))
        assertEquals("Blue 02 is not here yet 146", b.ticket(event.ticket(146)))
        a.restart()
        assertEquals(145L, a.working.uncheckedAdmission)
        assertEquals(grant, a.message(BLUE_02, Type.GRANT))
        take(b, BLUE_02, grant)
        val receipt = b.message(BLUE_02, Type.RECEIPT)

        assertEquals("Already used 145", b.ticket(event.ticket(145)))
        assertEquals("Admit 146", b.ticket(event.ticket(146)))
        assertEquals("Already used 146", b.ticket(event.ticket(146)))
        assertEquals("Go to Blue 02 146", a.ticket(event.ticket(146)))
        assertEquals("Admit 1", a.ticket(event.ticket(1)))

        // The same code again. The app only reads it where it waits for the code of another lane.
        val other = ask(b, BLUE_03, A)
        readAgain(b, grant)
        assertEquals(receipt, b.message(BLUE_02, Type.RECEIPT))
        assertEquals("Already used 146", b.ticket(event.ticket(146)))
        take(b, BLUE_03, release(a, other, BLUE_03, used = 0, movesLeft = 1))

        for (lane in listOf(BLUE_02, BLUE_03)) confirm(a, lane, b.message(lane, Type.RECEIPT))
        assertEquals("Go to Blue 02 147", a.ticket(event.ticket(147)))
        finish()
    }

    @Test
    fun threePhones() {
        val event = event(tickets = 500, spares = 2)
        val (a, b, c) = phones
        assertEquals("Admit 145", a.ticket(event.ticket(145)))
        take(b, BLUE_02, release(a, ask(b, BLUE_02, A), BLUE_02, used = 1, movesLeft = 1))
        assertEquals("Admit 146", b.ticket(event.ticket(146)))
        take(c, BLUE_02, release(b, ask(c, BLUE_02, B), BLUE_02, used = 2, movesLeft = 0))

        assertEquals("Already used 145", c.ticket(event.ticket(145)))
        assertEquals("Already used 146", c.ticket(event.ticket(146)))
        assertEquals("Admit 147", c.ticket(event.ticket(147)))
        assertEquals("Go to Blue 02 147", b.ticket(event.ticket(147)))
        assertEquals("Go to Blue 02 147", a.ticket(event.ticket(147)))
        assertFalse("C cannot give it away", BLUE_02 in c.working.movable)
        assertTrue(phones.none { it.working.possibleSources(BLUE_02).isEmpty() })
        confirm(b, BLUE_02, c.message(BLUE_02, Type.RECEIPT))
        confirm(a, BLUE_02, b.message(BLUE_02, Type.RECEIPT))
        finish()
    }

    /** One preparation, and then as many readings of the largest codes as anybody wants, in both directions. */
    @Test
    fun largestCodesCanBeReadAgainAndAgain() {
        event(tickets = 750, spares = 2)
        val (a, b, c) = phones
        take(b, BLUE_02, release(a, ask(b, BLUE_02, A), BLUE_02, used = 0, movesLeft = 1))
        take(c, BLUE_03, release(a, ask(c, BLUE_03, A), BLUE_03, used = 0, movesLeft = 1))
        val fromB = release(b, ask(c, BLUE_02, B), BLUE_02, used = 0, movesLeft = 0)
        val fromC = release(c, ask(b, BLUE_03, C), BLUE_03, used = 0, movesLeft = 0)
        assertTrue("two signed handovers", minOf(fromB.size(), fromC.size()) > 350)
        take(c, BLUE_02, fromB)
        take(b, BLUE_03, fromC)
        // These are never answered, and keep the page open on which any handover code can be read.
        ask(b, BLUE_05, A)
        ask(c, BLUE_04, A)
        val journals = phones.map { it.working.view.journalLength() }
        repeat(3) {
            readAgain(c, fromB, BLUE_04)
            readAgain(b, fromC, BLUE_05, BLUE_03)
        }
        assertEquals("nothing was written", journals, phones.map { it.working.view.journalLength() })
    }

    private fun ask(phone: DeskPhone, lane: Long, source: Int): Bytes {
        phone.desk.ask(lane, source)
        phone.settle()
        assertEquals(Place.Lane(lane), phone.desk.place)
        return phone.message(lane, Type.REQUEST)
    }

    private fun release(phone: DeskPhone, request: Bytes, lane: Long, used: Int, movesLeft: Int): Bytes {
        phone.desk.go(Place.Read(Purpose.REQUEST, lane))
        phone.show(request)
        val release = (phone.desk.place as Place.ConfirmRelease).release
        assertEquals(listOf(used, movesLeft), listOf(release.used, release.movesLeft))
        phone.desk.release(release)
        phone.settle()
        phone.takeAway()
        phone.desk.go(Place.Door)
        return phone.message(lane, Type.GRANT)
    }

    private fun take(phone: DeskPhone, lane: Long, grant: Bytes) {
        phone.desk.go(Place.Read(Purpose.GRANT, lane))
        phone.show(grant)
        assertEquals(Place.Lane(lane), phone.desk.place)
        assertEquals(Status.ACTIVE, phone.status(lane))
        phone.takeAway()
        phone.desk.go(Place.Door)
    }

    /** @param from a lane that this phone waits for, whose page offers to read a handover code */
    private fun readAgain(phone: DeskPhone, grant: Bytes, from: Long = BLUE_03, to: Long = BLUE_02) {
        assertEquals(Status.REQUESTED, phone.status(from))
        phone.desk.go(Place.Read(Purpose.GRANT, from))
        phone.show(grant)
        assertEquals("the page of the lane that the code is about", Place.Lane(to), phone.desk.place)
        assertEquals(Status.ACTIVE, phone.status(to))
        phone.takeAway()
        phone.desk.go(Place.Door)
    }

    private fun confirm(phone: DeskPhone, lane: Long, receipt: Bytes) {
        phone.desk.go(Place.Read(Purpose.RECEIPT, lane))
        phone.show(receipt)
        assertEquals(Status.SENT_CONFIRMED, phone.status(lane))
        phone.takeAway()
        phone.desk.go(Place.Door)
    }

    private fun finish() = phones.forEach {
        it.desk.finish()
        it.settle()
        assertEquals("CLOSED", it.working.view.phase().name)
        assertTrue(it.failures.isEmpty())
    }

    private companion object {
        const val A = 1
        const val B = 2
        const val C = 3
        const val BLUE_03 = 2L
        const val BLUE_04 = 3L
        const val BLUE_05 = 4L
    }
}
