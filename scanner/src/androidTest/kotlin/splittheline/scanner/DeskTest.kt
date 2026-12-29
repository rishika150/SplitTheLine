package splittheline.scanner

import android.content.pm.PackageManager
import androidx.test.platform.app.InstrumentationRegistry
import java.security.KeyStore
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import splittheline.core.Bytes
import splittheline.core.Venue
import splittheline.core.Venue.A
import splittheline.core.Venue.BLUE_02
import splittheline.core.Venue.E
import splittheline.core.Venue.F
import splittheline.core.scanner.LocalSnapshot.Message.Type
import splittheline.core.scanner.LocalSnapshot.Status
import splittheline.core.scanner.Phase

/** What volunteers do with three phones, from the first start on, without the drawing and the camera. */
class DeskTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val a = DeskPhone(context, "test-a")
    private val e = DeskPhone(context, "test-e")
    private val f = DeskPhone(context, "test-f")
    private val phones = mapOf(A to a, E to e, F to f)
    private lateinit var venue: Venue

    @Before
    fun joinTheEvent() {
        for (phone in phones.values) {
            phone.erase()
            phone.start()
        }
        venue = Venue(UUID.randomUUID(), 1_000, 4, 2, 2) { id ->
            phones[id]?.key()?.public ?: Venue.keyOf(id)
        }
        for (phone in phones.values) {
            phone.join(venue.signedManifest(), venue.start())
        }
    }

    @After
    fun forget() {
        for (phone in phones.values) {
            phone.close()
            phone.erase()
        }
    }

    @Test
    fun fromAToEToFWithALostReceiptAndRestarts() {
        assertEquals("Admit 145", a.ticket(venue.ticket(145)))
        assertEquals("Already used 145", a.ticket(venue.ticket(145)))
        assertEquals("Go to Blue 02 145", e.ticket(venue.ticket(145)))

        val request = ask(e, A)
        assertEquals("Blue 02 is not here yet 146", e.ticket(venue.ticket(146)))
        val grant = release(a, request)
        a.restart()
        assertEquals(145L, a.working.uncheckedAdmission)
        assertEquals(grant, a.message(BLUE_02, Type.GRANT))
        take(e, grant)
        e.restart()
        // The receipt never arrives.
        assertEquals("Go to Blue 02 146", a.ticket(venue.ticket(146)))
        assertEquals("Already used 145", e.ticket(venue.ticket(145)))
        assertEquals("Admit 146", e.ticket(venue.ticket(146)))
        assertEquals("Admit 1", a.ticket(venue.ticket(1)))

        val onward = release(e, ask(f, E))
        take(f, onward)
        confirm(e, f.message(BLUE_02, Type.RECEIPT))
        assertEquals("Already used 145", f.ticket(venue.ticket(145)))
        assertEquals("Already used 146", f.ticket(venue.ticket(146)))
        assertEquals("Admit 147", f.ticket(venue.ticket(147)))
        assertEquals("Go to Blue 02 147", e.ticket(venue.ticket(147)))
        assertFalse(BLUE_02 in f.working.movable)

        confirm(a, e.message(BLUE_02, Type.RECEIPT))
        for (phone in phones.values) phone.restart()
        assertEquals(
            listOf(Status.SENT_CONFIRMED, Status.SENT_CONFIRMED, Status.ACTIVE),
            phones.values.map { it.status(BLUE_02) },
        )
        assertEquals("Go to Blue 02 148", a.ticket(venue.ticket(148)))
        assertTrue(phones.values.all { it.failures.isEmpty() })
    }

    /** Looking at a request, or changing one's mind, gives nothing away. */
    @Test
    fun nothingIsGivenAwayBeforeItIsConfirmed() {
        val request = ask(e, A)
        a.desk.go(Place.Lane(BLUE_02))
        a.desk.go(Place.Read(Purpose.REQUEST, BLUE_02))
        a.show(request)
        val offered = (a.desk.place as Place.ConfirmRelease).release
        assertEquals(listOf(E, 0, 1), listOf(offered.to, offered.used, offered.movesLeft))
        assertEquals(Status.ACTIVE, a.status(BLUE_02))
        a.desk.back()

        assertEquals(Place.Lane(BLUE_02), a.desk.place)
        a.desk.go(Place.Door)
        assertEquals("Admit 146", a.ticket(venue.ticket(146)))
        // The same request still works later, and then says what has been used since.
        val grant = release(a, request)
        take(e, grant)
        assertEquals("Already used 146", e.ticket(venue.ticket(146)))
    }

    @Test
    fun wrongCodesAreExplainedAndChangeNothing() {
        val request = ask(e, A)
        val before = a.working.view
        a.desk.go(Place.Read(Purpose.REQUEST, 0))
        assertRefused(a, request, "It asks for Blue 02, which is another lane.")
        a.desk.go(Place.Read(Purpose.REQUEST, BLUE_02))
        assertRefused(a, venue.ticket(1), "It is a different kind of code.")
        assertRefused(a, Venue.northLawn().ticket(1), "It is a different kind of code.")
        a.desk.go(Place.Read(Purpose.RECEIPT, BLUE_02))
        assertRefused(a, request, "It is a different kind of code.")
        assertEquals(before, a.working.view)

        val grant = release(a, request)
        f.desk.go(Place.Read(Purpose.GRANT, BLUE_02))
        assertRefused(f, grant, "It is meant for another phone.")
        assertNull(f.status(BLUE_02))
        assertEquals("Cannot verify", a.ticket(grant))
        assertEquals("Cannot verify", a.ticket(Bytes.of("https://example.org".toByteArray())))
    }

    @Test
    fun anotherEventsCodeIsNotForThisPhone() {
        val stranger = DeskPhone(context, "test-stranger")
        stranger.erase()
        stranger.start()
        try {
            stranger.desk.go(Place.Read(Purpose.EVENT))
            assertRefused(
                stranger, venue.signedManifest(),
                "This event does not include this phone. Show the organizer its code again.",
            )
            assertTrue(stranger.station.state.value is StationState.New)
        } finally {
            stranger.close()
            stranger.erase()
        }
    }

    @Test
    fun twoMinutesWithoutUseLockThePhone() {
        a.time += Desk.UNUSED_MILLIS - 1
        a.desk.lockIfUnused()
        assertFalse(a.desk.isLocked)
        a.ticket(venue.ticket(1))
        a.time += Desk.UNUSED_MILLIS
        a.desk.lockIfUnused()
        assertTrue(a.desk.isLocked)

        a.desk.onPicture(venue.ticket(2))
        assertFalse(a.desk.isWorking)
        assertNull(a.desk.answer)
        a.desk.unlocked()
        assertEquals("Admit 2", a.ticket(venue.ticket(2)))
    }

    @Test
    fun aMissingKeyStopsThePhone() {
        a.close()
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(a.name)
        a.start()
        assertEquals(StationState.Stopped(Problem.KEY_MISSING), a.station.state.value)
        a.desk.onPicture(venue.ticket(1))
        assertFalse(a.desk.isWorking)
    }

    /** Otherwise the phone would look new, and could join the running event again with all its lanes. */
    @Test
    fun missingRecordsStopThePhone() {
        a.close()
        assertTrue(context.deleteDatabase(a.database.name))
        repeat(2) {
            a.start()
            assertEquals(StationState.Stopped(Problem.RECORDS_MISSING), a.station.state.value)
            a.close()
        }
        a.start()
    }

    @Test
    fun aDamagedDatabaseStopsThePhone() {
        a.close()
        java.io.File(a.database.path + "-wal").delete()
        a.database.writeBytes(ByteArray(8_192) { 0x5A })
        a.start()
        assertEquals(StationState.Stopped(Problem.RECORDS_UNREADABLE), a.station.state.value)
    }

    @Test
    fun aPhoneThatWasNotOpenedAdmitsNobody() {
        val phone = DeskPhone(context, "test-new")
        phone.erase()
        phone.start()
        try {
            val event = Venue(UUID.randomUUID(), 250, 1, 1, 2) { if (it == 1) phone.key().public else Venue.keyOf(it) }
            phone.desk.go(Place.Read(Purpose.EVENT))
            phone.show(event.signedManifest())
            phone.desk.join((phone.desk.place as Place.ConfirmEvent).event)
            phone.settle()
            assertEquals(Phase.READY, phone.working.view.phase())
            phone.show(event.ticket(1))
            assertEquals("Stop scanning", phone.desk.answer?.headline)
            repeat(100) {
                phone.time += 100
                phone.desk.onPicture(null)
            }
            assertNotNull("this has to be read and dismissed", phone.desk.answer)
        } finally {
            phone.close()
            phone.erase()
        }
    }

    @Test
    fun theAppHasNoWayToUseANetwork() {
        val requested = context.packageManager
            .getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions
            .orEmpty().filterNot { it.startsWith(context.packageName) }
        assertEquals(listOf("android.permission.CAMERA"), requested)
        assertTrue(runCatching { java.net.Socket("127.0.0.1", 9).close() }.isFailure)
        val flags = checkNotNull(context.applicationInfo).flags
        assertEquals(0, flags and android.content.pm.ApplicationInfo.FLAG_ALLOW_BACKUP)
    }

    private fun assertRefused(phone: DeskPhone, code: Bytes, why: String) {
        phone.show(code)
        assertEquals(why, phone.desk.refused?.replace('\u00a0', ' '))
        phone.takeAway()
        assertNull(phone.desk.refused)
    }

    private fun ask(phone: DeskPhone, source: Int): Bytes {
        phone.desk.go(Place.Ask)
        phone.desk.ask(BLUE_02, source)
        phone.settle()
        assertEquals(Place.Lane(BLUE_02), phone.desk.place)
        phone.desk.go(Place.Door)
        return phone.message(BLUE_02, Type.REQUEST)
    }

    private fun release(phone: DeskPhone, request: Bytes): Bytes {
        phone.desk.go(Place.Read(Purpose.REQUEST, BLUE_02))
        phone.show(request)
        phone.desk.release((phone.desk.place as Place.ConfirmRelease).release)
        phone.settle()
        assertEquals(Status.SENT_UNCONFIRMED, phone.status(BLUE_02))
        phone.desk.go(Place.Door)
        return phone.message(BLUE_02, Type.GRANT)
    }

    private fun take(phone: DeskPhone, grant: Bytes) {
        phone.desk.go(Place.Read(Purpose.GRANT, BLUE_02))
        phone.show(grant)
        assertEquals(Status.ACTIVE, phone.status(BLUE_02))
        phone.desk.go(Place.Door)
    }

    private fun confirm(phone: DeskPhone, receipt: Bytes) {
        phone.desk.go(Place.Read(Purpose.RECEIPT, BLUE_02))
        phone.show(receipt)
        assertEquals(Status.SENT_CONFIRMED, phone.status(BLUE_02))
        phone.desk.go(Place.Door)
    }
}
