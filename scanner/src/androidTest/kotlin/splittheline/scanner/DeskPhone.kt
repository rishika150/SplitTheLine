package splittheline.scanner

import android.content.Context
import android.os.SystemClock
import java.security.KeyStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import splittheline.core.Bytes
import splittheline.core.scanner.LocalSnapshot.Message
import splittheline.core.scanner.LocalSnapshot.Status
import splittheline.core.scanner.Outcome
import splittheline.scanner.camera.CodeGate
import splittheline.scanner.keys.DeviceKey

/** One phone as its volunteer uses it, with pictures held in front of it and time that is set by hand. */
class DeskPhone(private val context: Context, val name: String) : AutoCloseable {
    var time = 1_000_000L
    val failures = mutableListOf<Outcome>()
    lateinit var station: Station
        private set
    lateinit var desk: Desk
        private set

    val working: StationState.Working get() = station.state.value as StationState.Working
    val database get() = context.getDatabasePath("$name.db")

    /** As after the process has ended: nothing is left but the files and the key. */
    fun start() {
        station = Station(context, name) { failure, _ -> failures += failure }
        desk = Desk(station, CoroutineScope(Dispatchers.Unconfined)) { time }
        runBlocking { station.start() }
    }

    fun restart() {
        close()
        start()
    }

    /** Holds a code in front of the camera, waits for the answer, and takes it away. */
    fun show(code: Bytes) {
        desk.onPicture(code)
        settle()
    }

    fun takeAway() {
        repeat(30) {
            time += 100
            desk.onPicture(null)
        }
        desk.nextTicket()
        check(CodeGate.SHOWN_MILLIS < 3_000)
    }

    fun ticket(code: Bytes): String {
        show(code)
        val answer = checkNotNull(desk.answer) { "no answer" }
        takeAway()
        return listOfNotNull(answer.headline, answer.ticket).joinToString(" ")
            .replace('\u00a0', ' ')
    }

    fun settle() {
        val deadline = SystemClock.elapsedRealtime() + 10_000
        while (desk.isWorking) {
            check(SystemClock.elapsedRealtime() < deadline) { "still working" }
            Thread.sleep(2)
        }
    }

    fun status(lane: Long): Status? = working.view.group(lane).map { it.status() }.orElse(null)

    fun message(lane: Long, type: Message.Type): Bytes =
        checkNotNull(working.view.group(lane).get().message(type)).envelope()

    fun join(code: Bytes, start: Bytes) {
        desk.go(Place.Read(Purpose.EVENT))
        show(code)
        desk.join((desk.place as Place.ConfirmEvent).event)
        settle()
        desk.go(Place.Read(Purpose.START))
        show(start)
        assertEquals(Place.Door, desk.place)
        desk.onPicture(start)
        assertEquals("the opening code is not a ticket", null, desk.answer)
        assertEquals(true, desk.takeCodeAway)
        takeAway()
    }

    /** What the page for the organizer would show and save. */
    fun evidence(): Evidence {
        desk.prepareEvidence()
        settle()
        return checkNotNull(desk.evidence)
    }

    override fun close() = station.close()

    fun erase() {
        context.deleteDatabase("$name.db")
        context.deleteDatabase("$name-refused.db")
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(name)
    }

    fun key(): DeviceKey = checkNotNull(DeviceKey.find(name))
}
