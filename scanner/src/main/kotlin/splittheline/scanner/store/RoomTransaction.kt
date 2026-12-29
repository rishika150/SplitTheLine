package splittheline.scanner.store

import java.util.Optional
import splittheline.core.Bytes
import splittheline.core.FinalHead
import splittheline.core.GrantChain
import splittheline.core.JournalEntry
import splittheline.core.ProtocolException
import splittheline.core.Receipt
import splittheline.core.SignedManifest
import splittheline.core.TransferRequest
import splittheline.core.UsedBitmap
import splittheline.core.scanner.Enrollment
import splittheline.core.scanner.Holding
import splittheline.core.scanner.IncomingTransfer
import splittheline.core.scanner.OutgoingTransfer
import splittheline.core.scanner.Phase
import splittheline.core.scanner.StoreException
import splittheline.core.scanner.StoreTransaction

/** Maps the engine's records to rows. Every write has to change exactly one row. */
internal class RoomTransaction(private val records: RecordsDao) : StoreTransaction {
    private var failure: StoreException? = null

    /** Nothing may be committed once an operation has failed, even if the failure was swallowed. */
    fun requireIntact() {
        failure?.let { throw StoreException("an operation in this transaction failed", it) }
    }

    override fun enrollment(): Optional<Enrollment> = read {
        records.enrollment()?.let { row ->
            Enrollment(
                SignedManifest.decode(row.manifest),
                row.device,
                Phase.valueOf(row.phase),
                Optional.ofNullable(row.finalHead?.let(FinalHead::decode)),
            )
        }
    }

    override fun phase(): Phase = attempt("cannot read") {
        Phase.valueOf(records.phase() ?: throw StoreException("there is no enrollment"))
    }

    override fun insertEnrollment(enrollment: Enrollment) = insert {
        records.insert(
            EnrollmentRow(
                1, enrollment.device(), enrollment.manifest().encoded(), enrollment.phase().name,
                enrollment.finalHead().map(FinalHead::encoded).orElse(null),
            ),
        )
    }

    override fun open() = update { records.open() }

    override fun close(finalHead: FinalHead) = update { records.close(finalHead.encoded()) }

    override fun holding(group: Long): Optional<Holding> = read { records.holding(group)?.let(::holding) }

    override fun holdings(): List<Holding> = list(records::holdings, ::holding)

    override fun insertHolding(holding: Holding) = insert {
        records.insert(
            HoldingRow(holding.group(), holding.live(), holding.used().toByteArray(), holding.version()),
        )
    }

    override fun updateHolding(expected: Holding, next: Holding) = update {
        records.updateHolding(
            group = expected.group(),
            expectedLive = expected.live(),
            expectedUsed = expected.used().toByteArray(),
            expectedVersion = expected.version(),
            live = next.live(),
            used = next.used().toByteArray(),
            version = next.version(),
        )
    }

    override fun admissions(): List<Long> = attempt("cannot read") { records.admissions() }

    override fun isAdmitted(ticket: Long): Boolean = attempt("cannot read") { records.isAdmitted(ticket) }

    override fun insertAdmission(ticket: Long, journalSequence: Long) = insert {
        records.insert(AdmissionRow(ticket, journalSequence))
    }

    override fun request(group: Long, source: Int): Optional<TransferRequest> = read {
        records.request(group, source)?.let(TransferRequest::decode)
    }

    override fun requests(): List<TransferRequest> =
        list(records::requests) { TransferRequest.decode(it.envelope) }

    override fun insertRequest(request: TransferRequest) = insert {
        records.insert(
            RequestRow(request.group(), request.source(), request.nonce(), request.encoded()),
        )
    }

    override fun outgoing(group: Long): Optional<OutgoingTransfer> = read {
        records.outgoing(group)?.let(::outgoing)
    }

    override fun outgoing(): List<OutgoingTransfer> = list({ records.outgoing() }, ::outgoing)

    override fun insertOutgoing(chain: GrantChain) = insert {
        records.insert(
            OutgoingRow(chain.last().group(), chain.last().id(), chain.encoded(), receipt = null),
        )
    }

    override fun acknowledge(group: Long, receipt: Receipt) = update {
        records.acknowledge(group, receipt.grantId(), receipt.encoded())
    }

    override fun incoming(group: Long): Optional<IncomingTransfer> = read {
        records.incoming(group)?.let(::incoming)
    }

    override fun incoming(): List<IncomingTransfer> = list({ records.incoming() }, ::incoming)

    override fun insertIncoming(transfer: IncomingTransfer) = insert {
        val chain = transfer.chain()
        records.insert(
            IncomingRow(
                chain.last().group(), chain.last().id(), chain.encoded(), transfer.receipt().encoded(),
            ),
        )
    }

    override fun lastEntry(): Optional<JournalEntry> = read { records.lastEntry()?.let(::entry) }

    override fun entriesAfter(sequence: Long): List<JournalEntry> =
        list({ records.entriesAfter(sequence) }, ::entry)

    override fun append(entry: JournalEntry) = insert {
        records.insert(
            JournalRow(
                entry.sequence(),
                entry.previousDigest().toByteArray(),
                entry.kind().code(),
                entry.operationId().toByteArray(),
                entry.body().toByteArray(),
                entry.digest().toByteArray(),
            ),
        )
    }

    override fun hasEntry(kind: JournalEntry.Kind, operationId: ByteArray): Boolean =
        attempt("cannot read") { records.hasEntry(kind.code(), operationId) }

    private fun holding(row: HoldingRow) =
        Holding(row.group, row.live, UsedBitmap.of(row.used), row.version)

    private fun outgoing(row: OutgoingRow) = OutgoingTransfer(
        GrantChain.decode(row.envelope), Optional.ofNullable(row.receipt?.let(Receipt::decode)),
    )

    private fun incoming(row: IncomingRow) =
        IncomingTransfer(GrantChain.decode(row.envelope), Receipt.decode(row.receipt))

    private fun entry(row: JournalRow) = JournalEntry(
        row.sequence, Bytes.of(row.previousDigest), JournalEntry.Kind.of(row.kind),
        Bytes.of(row.operationId), Bytes.of(row.body), Bytes.of(row.digest),
    )

    private fun <T : Any> read(record: () -> T?): Optional<T> =
        attempt("cannot read") { Optional.ofNullable(record()) }

    private fun <R, T> list(rows: () -> List<R>, record: (R) -> T): List<T> =
        attempt("cannot read") { rows().map(record) }

    private fun insert(change: () -> Unit) = attempt("cannot write", change)

    private fun update(change: () -> Int) = attempt("cannot write") {
        if (change() != 1) {
            throw StoreException("the stored state is not what was expected")
        }
    }

    /** SQLite's own exceptions are unchecked on Android, and so are those for damaged values. */
    private fun <T> attempt(problem: String, operation: () -> T): T = try {
        operation()
    } catch (e: StoreException) {
        throw e.also { failure = it }
    } catch (e: ProtocolException) {
        throw StoreException("a stored record is damaged", e).also { failure = it }
    } catch (e: RuntimeException) {
        throw StoreException(problem, e).also { failure = it }
    }
}
