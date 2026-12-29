package splittheline.scanner

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import splittheline.core.Bytes
import splittheline.core.scanner.Command
import splittheline.core.scanner.Decision
import splittheline.core.scanner.LocalSnapshot
import splittheline.core.scanner.Outcome
import splittheline.scanner.camera.CodeGate
import splittheline.scanner.text.Instruction
import splittheline.scanner.text.Kind
import splittheline.scanner.text.instructionFor
import splittheline.scanner.text.nameOf
import splittheline.scanner.text.refusal

/** Where the volunteer is. Everything about lanes comes from the station's records, not from here. */
sealed interface Place {
    data object Door : Place

    data object Lanes : Place

    data object ThisPhone : Place

    /** Everything that this phone has, for the organizer. */
    data object HandIn : Place

    data object Finish : Place

    /** Choosing a lane to take over, and the phone that has it. */
    data object Ask : Place

    data class Lane(val group: Long) : Place

    /** The camera waits for one code of this kind. */
    data class Read(val purpose: Purpose, val group: Long? = null) : Place

    data class ConfirmEvent(val event: Offer.Event) : Place

    data class ConfirmRelease(val release: Release.Possible) : Place
}

enum class Purpose { EVENT, START, REQUEST, GRANT, RECEIPT }

/**
 * What is on the screen. It lives as long as the process, so that turning the screen off or leaving the
 * app never loses an answer. Only the main thread uses it.
 */
class Desk(
    private val station: Station,
    private val scope: CoroutineScope,
    private val now: () -> Long = SystemClock::elapsedRealtime,
) {
    var place: Place by mutableStateOf(Place.Door)
        private set

    /** The answer to the last ticket, only ever set after it was stored. */
    var answer: Instruction? by mutableStateOf(null)
        private set

    /** Why the last code for a handover or for setting up was not accepted. */
    var refused: String? by mutableStateOf(null)
        private set

    /** Made for the page that shows it, and gone with it. */
    var evidence: Evidence? by mutableStateOf(null)
        private set

    /** What became of the last file that somebody wanted to save. */
    var saved: Boolean? by mutableStateOf(null)
        private set

    var takeCodeAway: Boolean by mutableStateOf(false)
        private set

    var isWorking: Boolean by mutableStateOf(false)
        private set

    /** Nobody has used the phone for a while. Whoever takes it has to unlock it first. */
    var isLocked: Boolean by mutableStateOf(false)
        private set

    private var gate = CodeGate(now = now)
    private var lastUsed = now()

    fun go(place: Place) {
        used()
        if (!isWorking) open(place)
    }

    private fun open(place: Place) {
        this.place = place
        gate = CodeGate(gate.code, now)
        answer = null
        refused = null
        evidence = null
        saved = null
        takeCodeAway = false
    }

    fun back() = go(
        when (val from = place) {
            is Place.Lane, Place.Ask -> Place.Lanes
            is Place.Read -> from.group?.let(Place::Lane) ?: Place.Door
            is Place.ConfirmRelease -> Place.Lane(from.release.group.index())
            Place.HandIn, Place.Finish -> Place.ThisPhone
            else -> Place.Door
        },
    )

    /** @param seen the bytes of a code that is in front of the camera, or null */
    fun onPicture(seen: Bytes?) {
        if (isLocked || isWorking || station.state.value is StationState.Stopped) return
        val code = gate.onPicture(seen)
        if (code == null) {
            if (!gate.isAnswered) {
                answer = null
                refused = null
            }
            takeCodeAway = gate.waitsForRemoval
            return
        }
        used()
        val from = place
        work { if (from is Place.Read) decide(from, code) else admit(code) }
    }

    fun nextTicket() {
        used()
        gate.dismiss()
        if (!gate.isAnswered) {
            answer = null
            refused = null
            takeCodeAway = gate.waitsForRemoval
        }
    }

    private suspend fun admit(ticket: Bytes) {
        val decision = station.execute(Command.Admit(ticket))
        val view = (station.state.value as? StationState.Working)?.view
        val instruction = if (view == null) {
            Instruction(Kind.STOP, "Stop scanning", null, "Do not admit. The records cannot be read.")
        } else {
            instructionFor(decision, view)
        }
        gate.answered(mustBeDismissed = instruction.kind == Kind.STOP)
        answer = instruction
    }

    private suspend fun decide(from: Place.Read, code: Bytes) {
        when (from.purpose) {
            Purpose.EVENT -> when (val offer = station.offer(code)) {
                is Offer.Event -> open(Place.ConfirmEvent(offer))
                is Offer.Refused -> refuse(refusal(offer.outcome))
            }
            Purpose.START -> settle(station.execute(Command.Start(code)), Place.Door)
            Purpose.REQUEST -> when (val release = station.consider(code)) {
                is Release.Possible ->
                    if (release.group.index() == from.group) {
                        open(Place.ConfirmRelease(release))
                    } else {
                        refuse("It asks for ${nameOf(release.group)}, which is another lane.")
                    }
                is Release.Refused -> refuse(refusal(release.outcome, release.reason))
            }
            Purpose.GRANT -> settle(station.execute(Command.Import(code)), next = null)
            Purpose.RECEIPT -> settle(station.execute(Command.Acknowledge(code)), next = null)
        }
    }

    /** @param next null for the lane that the code was about, which need not be the one on the screen */
    private fun settle(decision: Decision, next: Place?) {
        when (decision.outcome().kind()) {
            Outcome.Kind.DONE, Outcome.Kind.REPEATED ->
                open(next ?: Place.Lane(decision.group().get().index()))
            else -> refuse(refusal(decision.outcome(), decision.detail().orElse(null)))
        }
    }

    private fun refuse(why: String) {
        gate.answered(mustBeDismissed = true)
        refused = why
    }

    fun join(event: Offer.Event) = work {
        val outcome = station.join(event)
        open(Place.Door)
        if (outcome.kind() != Outcome.Kind.DONE && outcome.kind() != Outcome.Kind.REPEATED) {
            refused = refusal(outcome)
        }
    }

    fun ask(group: Long, source: Int) = work {
        val decision = station.execute(Command.Request(group, source))
        if (decision.message().isPresent) {
            open(Place.Lane(group))
        } else {
            refused = refusal(decision.outcome())
        }
    }

    /** Cannot be undone. The caller has had it confirmed, and the person has unlocked the phone. */
    fun release(release: Release.Possible) = work {
        val decision = station.execute(Command.Export(release.request))
        if (decision.message().isPresent) {
            open(Place.Lane(release.group.index()))
        } else {
            refused = refusal(decision.outcome(), decision.detail().orElse(null))
        }
    }

    /** Called by the pages that show evidence, whenever there may be more of it than before. */
    fun prepareEvidence() {
        if (!isWorking) work { evidence = station.evidence() }
    }

    fun fileSaved(worked: Boolean) {
        used()
        saved = worked
    }

    /** A file instead of the event code, for events that do not fit into one. */
    fun openEvent(file: ByteArray?) = work {
        when (val offer = file?.let { station.offer(Bytes.of(it)) }) {
            is Offer.Event -> open(Place.ConfirmEvent(offer))
            is Offer.Refused -> refused = refusal(offer.outcome)
            null -> refused = "The file cannot be read."
        }
    }

    /** Ends the event on this phone, and with it every lane that is still here. Cannot be undone. */
    fun finish() = work {
        val decision = station.execute(Command.Close())
        if (decision.outcome().kind() == Outcome.Kind.DONE || decision.outcome().kind() == Outcome.Kind.REPEATED) {
            open(Place.Door)
        } else {
            refused = refusal(decision.outcome())
        }
    }

    fun admissionChecked() {
        used()
        station.admissionChecked()
    }

    /** Called about once a second while the app is on the screen. */
    fun lockIfUnused() {
        if (!isLocked && !isWorking && now() - lastUsed >= UNUSED_MILLIS) {
            isLocked = true
        }
    }

    fun unlocked() {
        used()
        isLocked = false
    }

    fun used() {
        lastUsed = now()
    }

    private fun work(task: suspend () -> Unit): Job {
        isWorking = true
        used()
        return scope.launch {
            try {
                task()
            } finally {
                isWorking = false
            }
        }
    }

    companion object {
        const val UNUSED_MILLIS = 120_000L
    }
}

/** The signed message of this kind that the other phone may still need. */
fun LocalSnapshot.GroupView.message(type: LocalSnapshot.Message.Type): LocalSnapshot.Message? =
    messages().find { it.type() == type }

/** Phones that could have a lane, for the volunteer to pick from. */
fun StationState.Working.possibleSources(group: Long): List<Int> =
    manifest.devices().map { it.id() }.filter { it != view.device() && manifest.mayHold(it, group) }
        .sortedBy(::nameOf)
