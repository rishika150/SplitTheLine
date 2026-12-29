package splittheline.scanner

import android.content.Context
import java.security.GeneralSecurityException
import java.util.concurrent.Executors
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import splittheline.core.Bytes
import splittheline.core.EventManifest
import splittheline.core.FinalHead
import splittheline.core.Fingerprint
import splittheline.core.GrantChain
import splittheline.core.JournalEntry
import splittheline.core.ProtocolException
import splittheline.core.RecordSigner
import splittheline.core.SignedManifest
import splittheline.core.TicketGroup
import splittheline.core.TransferRequest
import splittheline.core.scanner.Command
import splittheline.core.scanner.Decision
import splittheline.core.scanner.FailureLog
import splittheline.core.scanner.LocalSnapshot
import splittheline.core.scanner.NonceSource
import splittheline.core.scanner.Outcome
import splittheline.core.scanner.RecoveryException
import splittheline.core.scanner.Scanner
import splittheline.core.scanner.StoreException
import splittheline.evidence.EvidenceBatch
import splittheline.evidence.EvidenceFile
import splittheline.evidence.RefusedScan
import splittheline.scanner.keys.DeviceKey
import splittheline.scanner.store.RefusedScans
import splittheline.scanner.store.RoomScannerStore

/**
 * This phone at its one event: the shared engine, its records and its key. Everything runs one after
 * the other on a single thread. Once begun, a command is always finished, even if nobody waits for the
 * answer any more.
 */
class Station(
    private val context: Context,
    private val name: String = "scanner",
    private val failures: FailureLog,
) : AutoCloseable {
    private val worker = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val store = RoomScannerStore(context, "$name.db")
    private val refused = RefusedScans(context, "$name-refused.db")
    private val current = MutableStateFlow<StationState>(StationState.Starting)
    private var key: DeviceKey? = null
    private var scanner: Scanner? = null

    val state: StateFlow<StationState> = current.asStateFlow()

    /** Continues from what is stored, or refuses to. Nothing is ever repaired or replaced here. */
    suspend fun start() = onWorker {
        current.value = try {
            load()
        } catch (e: GeneralSecurityException) {
            failures.record(Outcome.SIGNING_FAILED, e)
            StationState.Stopped(Problem.KEY_UNAVAILABLE)
        }
    }

    private fun load(): StationState {
        val found = DeviceKey.find(name)
        // The records are always created before the key, so a key alone means that they were removed.
        if (found != null && !context.getDatabasePath("$name.db").exists()) {
            return StationState.Stopped(Problem.RECORDS_MISSING)
        }
        key = found
        try {
            scanner = Scanner.open(
                store,
                found?.signer ?: RecordSigner { throw GeneralSecurityException("there is no key") },
                NonceSource.secure(),
                failures,
            )
        } catch (e: RecoveryException) {
            if (e.problem() != RecoveryException.Problem.NOT_ENROLLED) {
                failures.record(Outcome.STORAGE_FAILURE, e)
                return StationState.Stopped(
                    if (e.problem() == RecoveryException.Problem.UNREADABLE) {
                        Problem.RECORDS_UNREADABLE
                    } else {
                        Problem.RECORDS_DAMAGED
                    },
                )
            }
            val new = (found ?: DeviceKey.create(name)).also { key = it }
            return StationState.New(Bytes.of(new.public.encoded), Fingerprint.of(new.public))
        }
        val working = checkNotNull(scanner)
        return when {
            found == null -> StationState.Stopped(Problem.KEY_MISSING)
            !working.manifest().enrolls(working.device(), found.public) ->
                StationState.Stopped(Problem.KEY_MISSING)
            else -> try {
                val view = working.snapshot()
                StationState.Working(
                    working.manifest(), view, Key(Fingerprint.of(found.public), found.protection()),
                    movable(view, working), view.lastAdmission().orElse(null),
                )
            } catch (e: StoreException) {
                unreadable(e)
            }
        }
    }

    /** What an event code would make of this phone. Nothing is stored yet. */
    suspend fun offer(code: Bytes): Offer = onWorker {
        val signed = try {
            SignedManifest.decode(code.toByteArray()).also { it.verify(it.manifest().issuerKey()) }
        } catch (_: ProtocolException) {
            return@onWorker Offer.Refused(Outcome.INVALID_MANIFEST)
        }
        val mine = checkNotNull(key).public
        val device = signed.manifest().devices().find { signed.manifest().enrolls(it.id(), mine) }
            ?: return@onWorker Offer.Refused(Outcome.NOT_ENROLLED)
        Offer.Event(code, signed.manifest(), device.id())
    }

    /** Only after somebody has compared the event's numbers with the organizer's. */
    suspend fun join(event: Offer.Event): Outcome = onWorker {
        val decision = Scanner.enroll(
            store, event.code.toByteArray(), event.manifest.issuerKey(), event.device,
            checkNotNull(key).public, failures,
        )
        current.value = load()
        decision.outcome()
    }

    /** Returns only after the outcome has been stored, and the state shows it. */
    suspend fun execute(command: Command): Decision = onWorker {
        val working = checkNotNull(scanner)
        val before = checkNotNull(current.value as? StationState.Working)
        val decision = working.execute(command)
        if (command is Command.Admit) {
            remember(decision, before.view.journalLength())
        }
        current.value = try {
            val view = working.snapshot()
            // Admissions are what has to be quick, and they never move a lane.
            before.copy(
                view = view,
                movable = if (command is Command.Admit) before.movable else movable(view, working),
            )
        } catch (e: StoreException) {
            unreadable(e)
        }
        decision
    }

    /** Only for the organizer. Whether it works makes no difference to the answer at the door. */
    private fun remember(decision: Decision, afterSequence: Long) {
        val reason = RefusedScan.reasonOf(decision).orElse(null) ?: return
        try {
            refused.add(reason, afterSequence, decision.ticket().orElse(null))
        } catch (e: RuntimeException) {
            failures.record(Outcome.STORAGE_FAILURE, e)
        }
    }

    /**
     * Everything that this phone has recorded, signed with its key. It can be made as often as anybody
     * likes. Null if it cannot be read or signed now.
     */
    suspend fun evidence(): Evidence? = onWorker {
        val working = checkNotNull(scanner)
        try {
            val entries = working.journalAfter(0)
            val scans = try {
                refused.all()
            } catch (e: RuntimeException) {
                failures.record(Outcome.STORAGE_FAILURE, e)
                emptyList()
            }
            val end = working.snapshot().finalHead().map { FinalHead.decode(it.toByteArray()) }
            val batches = EvidenceBatch.split(
                working.manifest(), working.device(), entries, scans, end, checkNotNull(key).signer,
            )
            val only = batches.singleOrNull()?.encoded()?.takeIf { it.size <= Evidence.LARGEST_CODE }
            Evidence(only?.let(Bytes::of), EvidenceFile.write(batches), entries.size, scans.size, end.isPresent)
        } catch (e: StoreException) {
            failures.record(Outcome.STORAGE_FAILURE, e)
            null
        } catch (e: GeneralSecurityException) {
            failures.record(Outcome.SIGNING_FAILED, e)
            null
        }
    }

    /**
     * What releasing a lane for this request would mean, so that somebody can confirm it. The engine
     * checks all of it again when it happens.
     */
    suspend fun consider(code: Bytes): Release = onWorker {
        val working = checkNotNull(scanner)
        val manifest = working.manifest()
        val request = try {
            TransferRequest.decode(code.toByteArray()).also { it.verify(manifest) }
        } catch (e: ProtocolException) {
            return@onWorker Release.Refused(Outcome.INVALID_MESSAGE, e.reason())
        }
        val group = manifest.group(request.group())
        if (request.source() != working.device()) {
            return@onWorker Release.Refused(Outcome.NOT_FOR_THIS_DEVICE)
        }
        val used = working.snapshot().group(group.index()).flatMap { it.used() }.orElse(null)
            ?: return@onWorker Release.Refused(Outcome.NOT_HOLDER)
        Release.Possible(
            code, group, request.recipient(), used.count(),
            movesLeft = manifest.maxTransfers() - movesOf(group, working) - 1,
        )
    }

    private fun movable(view: LocalSnapshot, scanner: Scanner): Set<Long> = view.groups()
        .filter { movesOf(it.group(), scanner) < scanner.manifest().maxTransfers() }
        .map { it.group().index() }.toSet()

    private fun movesOf(group: TicketGroup, scanner: Scanner): Int = scanner.journalAfter(0)
        .filter { it.kind() == JournalEntry.Kind.IMPORTED }
        .map { GrantChain.decode(it.body().toByteArray()) }
        .find { it.last().group() == group.index() }?.hops()?.size ?: 0

    /** A supervisor has looked at the last admission before the restart. */
    fun admissionChecked() {
        val state = current.value
        if (state is StationState.Working) {
            current.compareAndSet(state, state.copy(uncheckedAdmission = null))
        }
    }

    override fun close() {
        worker.close()
        store.close()
        refused.close()
    }

    private fun unreadable(cause: StoreException): StationState {
        failures.record(Outcome.STORAGE_FAILURE, cause)
        return StationState.Stopped(Problem.RECORDS_UNREADABLE)
    }

    private suspend fun <T> onWorker(work: () -> T): T = withContext(NonCancellable + worker) { work() }
}

sealed interface StationState {
    data object Starting : StationState

    /** @param code this phone's public key, for the organizer */
    data class New(val code: Bytes, val fingerprint: String) : StationState

    /**
     * @param movable lanes that have not yet been handed over as often as this event allows
     * @param uncheckedAdmission the last ticket admitted before this start. Nobody can tell whether its
     *     green screen was seen.
     */
    data class Working(
        val manifest: EventManifest,
        val view: LocalSnapshot,
        val key: Key,
        val movable: Set<Long>,
        val uncheckedAdmission: Long? = null,
    ) : StationState

    /** This phone must not scan. Its records stay as they are. */
    data class Stopped(val problem: Problem) : StationState
}

/**
 * What the organizer gets from this phone.
 *
 * @param code all of it as one code, if it is short enough
 * @param isFinal whether the phone has finished, so that nothing can be added any more
 */
class Evidence(
    val code: Bytes?, val file: ByteArray, val entries: Int, val refused: Int, val isFinal: Boolean,
) {
    companion object {
        /** What a code of the largest size holds that phones and cameras are asked to read here. */
        const val LARGEST_CODE = 666
    }
}

data class Key(val fingerprint: String, val protection: DeviceKey.Protection)

enum class Problem { KEY_MISSING, KEY_UNAVAILABLE, RECORDS_MISSING, RECORDS_DAMAGED, RECORDS_UNREADABLE }

sealed interface Offer {
    data class Event(val code: Bytes, val manifest: EventManifest, val device: Int) : Offer

    data class Refused(val outcome: Outcome) : Offer
}

sealed interface Release {
    data class Possible(
        val request: Bytes,
        val group: TicketGroup,
        val to: Int,
        val used: Int,
        val movesLeft: Int,
    ) : Release

    data class Refused(val outcome: Outcome, val reason: ProtocolException.Reason? = null) : Release
}
