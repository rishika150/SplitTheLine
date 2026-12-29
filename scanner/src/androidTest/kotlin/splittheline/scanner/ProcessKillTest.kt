package splittheline.scanner

import android.app.ActivityManager
import android.os.SystemClock
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import splittheline.core.Bytes
import splittheline.core.Venue
import splittheline.core.Venue.A
import splittheline.core.Venue.BLUE_02
import splittheline.core.Venue.E
import splittheline.core.scanner.Command
import splittheline.core.scanner.Decision
import splittheline.core.scanner.LocalSnapshot
import splittheline.core.scanner.LocalSnapshot.Status
import splittheline.core.scanner.NonceSource
import splittheline.core.scanner.Outcome
import splittheline.core.scanner.Scanner

/**
 * Kills a real process on either side of a commit, for every command of a handover. This is about the
 * process. It does not test what the phone's storage keeps after losing power.
 */
class ProcessKillTest {
    @get:Rule val phones = TestPhones()

    @Test
    fun anInterruptedAdmission() {
        join(A)
        val admit = Command.Admit(phones.venue.ticket(145))
        interrupt(A, admit, before = Outcome.ADMITTED, after = Outcome.ALREADY_ADMITTED) { killedAfter ->
            // Nobody saw a green screen, so a supervisor has to look at this one.
            assertEquals(if (killedAfter) 145L else null, lastAdmission().orElse(null))
        }
    }

    @Test
    fun anInterruptedRequest() {
        join(E)
        interrupt(
            E, Command.Request(BLUE_02, A), Outcome.REQUESTED, Outcome.ALREADY_REQUESTED,
        ) { killedAfter -> assertEquals(if (killedAfter) Status.REQUESTED else null, status()) }
    }

    @Test
    fun anInterruptedExport() {
        join(A)
        join(E)
        val request = run(E, Command.Request(BLUE_02, A)).message().get()
        interrupt(
            A, Command.Export(request), Outcome.EXPORTED, Outcome.ALREADY_EXPORTED,
        ) { killedAfter ->
            assertEquals(if (killedAfter) Status.SENT_UNCONFIRMED else Status.ACTIVE, status())
        }
        assertEquals(Outcome.TRANSFER_PENDING, run(A, Command.Admit(phones.venue.ticket(146))).outcome())
        val grant = snapshot(A).group(BLUE_02).get().messages().single().envelope()
        assertEquals(Outcome.IMPORTED, run(E, Command.Import(grant)).outcome())
    }

    @Test
    fun anInterruptedImport() {
        val grant = exportFromAToE()
        interrupt(
            E, Command.Import(grant), Outcome.IMPORTED, Outcome.ALREADY_IMPORTED,
        ) { killedAfter ->
            assertEquals(if (killedAfter) Status.ACTIVE else Status.REQUESTED, status())
        }
        assertEquals(Outcome.ADMITTED, run(E, Command.Admit(phones.venue.ticket(146))).outcome())
    }

    @Test
    fun anInterruptedReceipt() {
        val receipt = run(E, Command.Import(exportFromAToE())).message().get()
        interrupt(
            A, Command.Acknowledge(receipt), Outcome.ACKNOWLEDGED, Outcome.ALREADY_ACKNOWLEDGED,
        ) { killedAfter ->
            assertEquals(if (killedAfter) Status.SENT_CONFIRMED else Status.SENT_UNCONFIRMED, status())
        }
    }

    private fun LocalSnapshot.status(): Status? = group(BLUE_02).map { it.status() }.orElse(null)

    private fun exportFromAToE(): Bytes {
        join(A)
        join(E)
        val request = run(E, Command.Request(BLUE_02, A)).message().get()
        return run(A, Command.Export(request)).message().get()
    }

    /** Killed before the commit nothing has happened. Killed after it, everything has, once. */
    private fun interrupt(
        device: Int, command: Command, before: Outcome, after: Outcome,
        recovered: LocalSnapshot.(killedAfter: Boolean) -> Unit,
    ) {
        val earlier = snapshot(device)
        kill(device, command, afterCommit = false)
        assertEquals(earlier, snapshot(device))
        snapshot(device).recovered(false)

        kill(device, command, afterCommit = true)
        val stored = snapshot(device)
        assertEquals(earlier.journalLength() + 1, stored.journalLength())
        stored.recovered(true)

        val repeated = run(device, command)
        assertEquals(after, repeated.outcome())
        assertEquals(stored, snapshot(device))
        // The expected first outcome is what the killed process never got to say.
        assertEquals(before.name.removePrefix("ALREADY_"), after.name.removePrefix("ALREADY_"))
        repeated.message().ifPresent { shown ->
            assertEquals(stored.group(BLUE_02).get().messages().last().envelope(), shown)
        }
    }

    private fun kill(device: Int, command: Command, afterCommit: Boolean) {
        val barrier = InterruptedCommands.barrier(phones.context)
        barrier.delete()
        phones.context.startService(
            InterruptedCommands.intent(
                phones.context, phones.database(device), phones.alias(device), afterCommit, command,
            ),
        )
        waitUntil("the barrier is reached") { barrier.exists() }
        waitUntil("the process is dead") { !isRunning() }
        barrier.delete()
    }

    private fun isRunning(): Boolean {
        val manager = phones.context.getSystemService(ActivityManager::class.java)
        return manager.runningAppProcesses.orEmpty()
            .any { it.processName.endsWith(InterruptedCommands.PROCESS_SUFFIX) }
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 20_000
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < deadline) { "waited too long until $what" }
            Thread.sleep(5)
        }
    }

    private fun join(device: Int) {
        val decision = Scanner.enroll(
            phones.open(device), phones.venue.signedManifest().toByteArray(), Venue.issuerKey(),
            device, phones.key(device),
        ) { _, cause -> throw AssertionError(cause) }
        phones.close(device)
        assertEquals(Outcome.ENROLLED, decision.outcome())
        assertEquals(Outcome.OPENED, run(device, Command.Start(phones.venue.start())).outcome())
    }

    private fun run(device: Int, command: Command): Decision = open(device) { execute(command) }

    private fun snapshot(device: Int): LocalSnapshot = open(device) { snapshot() }

    /** Opens the database anew every time, so that only the file counts. */
    private fun <T> open(device: Int, use: Scanner.() -> T): T = try {
        Scanner.open(phones.open(device), phones.signer(device), NonceSource.secure()) { _, cause ->
            throw AssertionError(cause)
        }.use()
    } finally {
        phones.close(device)
    }
}
