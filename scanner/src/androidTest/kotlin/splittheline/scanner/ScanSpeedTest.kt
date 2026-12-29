package splittheline.scanner

import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import splittheline.core.Venue
import splittheline.core.Venue.A
import splittheline.core.scanner.Command
import splittheline.core.scanner.NonceSource
import splittheline.core.scanner.Outcome
import splittheline.core.scanner.Scanner

/**
 * How long a decision takes, from the bytes of a ticket to the answer that may be shown, with everything written
 * down. The camera is not part of it. Only runs when it is asked for, because the result says something about one
 * phone and is no reason to fail:
 *
 *     adb shell am instrument -w -e measure true -e class splittheline.scanner.ScanSpeedTest \
 *         splittheline.scanner.test/androidx.test.runner.AndroidJUnitRunner
 */
class ScanSpeedTest {
    @get:Rule val phones = TestPhones()

    @Test
    fun aThousandAdmissions() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("measure") == "true")
        val venue = Venue(UUID.randomUUID(), 8_000, 4, 2, 2, phones::key)
        val store = phones.open(A)
        Scanner.enroll(store, venue.signedManifest().toByteArray(), Venue.issuerKey(), A, phones.key(A)) { _, _ -> }
        val scanner = Scanner.open(store, phones.signer(A), NonceSource.secure()) { _, _ -> }
        assertEquals(Outcome.OPENED, scanner.execute(Command.Start(venue.start())).outcome())
        val tickets = venue.manifest().groups().filter { it.owner() == A }
            .flatMap { group -> group.firstTicket()..group.lastTicket() }
            .take(WARM_UP + SCANS).map(venue::ticket)
        val millis = tickets.map { ticket ->
            val begin = SystemClock.elapsedRealtimeNanos()
            assertEquals(Outcome.ADMITTED, scanner.execute(Command.Admit(ticket)).outcome())
            scanner.snapshot()
            (SystemClock.elapsedRealtimeNanos() - begin) / 1e6
        }.drop(WARM_UP).sorted()
        assertEquals(SCANS, millis.size)
        val text = "%s %s, Android %s: %d admissions, p50 %.1f ms, p95 %.1f ms, worst %.1f ms\n".format(
            Build.MANUFACTURER, Build.MODEL, Build.VERSION.RELEASE, millis.size,
            millis[millis.size / 2], millis[millis.size * 95 / 100], millis.last(),
        )
        instrumentation.sendStatus(0, Bundle().apply { putString("stream", "\n$text") })
    }

    private companion object {
        const val WARM_UP = 100
        const val SCANS = 1_000
    }
}
