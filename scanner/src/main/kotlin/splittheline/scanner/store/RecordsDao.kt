package splittheline.scanner.store

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/** Every insert fails if its key is taken. Every update returns how many rows it changed. */
@Dao
interface RecordsDao {
    @Query("SELECT * FROM enrollment")
    fun enrollment(): EnrollmentRow?

    @Query("SELECT phase FROM enrollment")
    fun phase(): String?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    fun insert(row: EnrollmentRow)

    @Query("UPDATE enrollment SET phase = 'OPEN' WHERE phase = 'READY'")
    fun open(): Int

    @Query("UPDATE enrollment SET phase = 'CLOSED', final_head = :finalHead WHERE phase != 'CLOSED'")
    fun close(finalHead: ByteArray): Int

    @Query("SELECT * FROM holding WHERE ticket_group = :group")
    fun holding(group: Long): HoldingRow?

    @Query("SELECT * FROM holding ORDER BY ticket_group")
    fun holdings(): List<HoldingRow>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    fun insert(row: HoldingRow)

    @Query(
        "UPDATE holding SET live = :live, used = :used, version = :version" +
            " WHERE ticket_group = :group AND live = :expectedLive AND used = :expectedUsed" +
            " AND version = :expectedVersion",
    )
    fun updateHolding(
        group: Long,
        expectedLive: Boolean,
        expectedUsed: ByteArray,
        expectedVersion: Long,
        live: Boolean,
        used: ByteArray,
        version: Long,
    ): Int

    @Query("SELECT ticket FROM admission ORDER BY sequence")
    fun admissions(): List<Long>

    @Query("SELECT EXISTS (SELECT 1 FROM admission WHERE ticket = :ticket)")
    fun isAdmitted(ticket: Long): Boolean

    @Insert(onConflict = OnConflictStrategy.ABORT)
    fun insert(row: AdmissionRow)

    @Query("SELECT envelope FROM request WHERE ticket_group = :group AND source = :source")
    fun request(group: Long, source: Int): ByteArray?

    @Query("SELECT * FROM request ORDER BY ticket_group, source")
    fun requests(): List<RequestRow>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    fun insert(row: RequestRow)

    @Query("SELECT * FROM outgoing_grant WHERE ticket_group = :group")
    fun outgoing(group: Long): OutgoingRow?

    @Query("SELECT * FROM outgoing_grant ORDER BY ticket_group")
    fun outgoing(): List<OutgoingRow>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    fun insert(row: OutgoingRow)

    @Query(
        "UPDATE outgoing_grant SET receipt = :receipt" +
            " WHERE ticket_group = :group AND grant_id = :grantId AND receipt IS NULL",
    )
    fun acknowledge(group: Long, grantId: ByteArray, receipt: ByteArray): Int

    @Query("SELECT * FROM incoming_grant WHERE ticket_group = :group")
    fun incoming(group: Long): IncomingRow?

    @Query("SELECT * FROM incoming_grant ORDER BY ticket_group")
    fun incoming(): List<IncomingRow>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    fun insert(row: IncomingRow)

    @Query("SELECT * FROM journal ORDER BY sequence DESC LIMIT 1")
    fun lastEntry(): JournalRow?

    @Query("SELECT * FROM journal WHERE sequence > :sequence ORDER BY sequence")
    fun entriesAfter(sequence: Long): List<JournalRow>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    fun insert(row: JournalRow)

    @Query("SELECT EXISTS (SELECT 1 FROM journal WHERE kind = :kind AND operation_id = :operationId)")
    fun hasEntry(kind: Int, operationId: ByteArray): Boolean
}
