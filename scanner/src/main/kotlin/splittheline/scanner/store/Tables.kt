package splittheline.scanner.store

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/*
 * One database holds one device's records for one event. The tables are the same as those of the JVM
 * store. What Room cannot declare, such as value ranges, is in Triggers.kt.
 */

@Entity(tableName = "enrollment")
class EnrollmentRow(
    @PrimaryKey val id: Int,
    val device: Int,
    val manifest: ByteArray,
    val phase: String,
    @ColumnInfo(name = "final_head") val finalHead: ByteArray?,
)

@Entity(
    tableName = "journal",
    indices = [
        Index("digest", unique = true),
        Index("kind", "operation_id", unique = true),
    ],
)
class JournalRow(
    @PrimaryKey val sequence: Long,
    @ColumnInfo(name = "previous_digest") val previousDigest: ByteArray,
    val kind: Int,
    @ColumnInfo(name = "operation_id") val operationId: ByteArray,
    val body: ByteArray,
    val digest: ByteArray,
)

@Entity(tableName = "holding")
class HoldingRow(
    @PrimaryKey @ColumnInfo(name = "ticket_group") val group: Long,
    val live: Boolean,
    val used: ByteArray,
    val version: Long,
)

@Entity(
    tableName = "admission",
    indices = [Index("sequence", unique = true)],
    foreignKeys = [
        ForeignKey(JournalRow::class, parentColumns = ["sequence"], childColumns = ["sequence"]),
    ],
)
class AdmissionRow(@PrimaryKey val ticket: Long, val sequence: Long)

@Entity(
    tableName = "request",
    primaryKeys = ["ticket_group", "source"],
    indices = [Index("nonce", unique = true)],
)
class RequestRow(
    @ColumnInfo(name = "ticket_group") val group: Long,
    val source: Int,
    val nonce: ByteArray,
    val envelope: ByteArray,
)

@Entity(
    tableName = "outgoing_grant",
    indices = [Index("grant_id", unique = true)],
    foreignKeys = [
        ForeignKey(
            HoldingRow::class,
            parentColumns = ["ticket_group"],
            childColumns = ["ticket_group"],
        ),
    ],
)
class OutgoingRow(
    @PrimaryKey @ColumnInfo(name = "ticket_group") val group: Long,
    @ColumnInfo(name = "grant_id") val grantId: ByteArray,
    val envelope: ByteArray,
    val receipt: ByteArray?,
)

@Entity(
    tableName = "incoming_grant",
    indices = [Index("grant_id", unique = true)],
    foreignKeys = [
        ForeignKey(
            HoldingRow::class,
            parentColumns = ["ticket_group"],
            childColumns = ["ticket_group"],
        ),
    ],
)
class IncomingRow(
    @PrimaryKey @ColumnInfo(name = "ticket_group") val group: Long,
    @ColumnInfo(name = "grant_id") val grantId: ByteArray,
    val envelope: ByteArray,
    val receipt: ByteArray,
)
