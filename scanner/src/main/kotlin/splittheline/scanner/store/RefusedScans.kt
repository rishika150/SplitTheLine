package splittheline.scanner.store

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import java.util.Optional
import splittheline.evidence.RefusedScan

@Entity(tableName = "refused_scan")
class RefusedRow(
    @PrimaryKey(autoGenerate = true) val number: Long,
    @ColumnInfo(name = "after_sequence") val afterSequence: Long,
    val reason: String,
    val ticket: Long?,
)

@Dao
interface RefusedDao {
    @Insert
    fun insert(row: RefusedRow)

    @Query("SELECT * FROM refused_scan ORDER BY number LIMIT :most")
    fun first(most: Int): List<RefusedRow>

    @Query("SELECT count(*) FROM refused_scan")
    fun count(): Int
}

@Database(entities = [RefusedRow::class], version = 1)
abstract class RefusedDatabase : RoomDatabase() {
    abstract fun refused(): RefusedDao
}

/**
 * Tickets that this phone has turned away, for the organizer to look at later. They are in a database of
 * their own, so that nothing that goes wrong here can touch the records that decide about tickets. What a
 * ticket that is not genuine claims to be is not stored.
 */
class RefusedScans(private val context: Context, private val name: String) : AutoCloseable {
    private val database by lazy {
        Room.databaseBuilder(context, RefusedDatabase::class.java, name).build()
    }

    /** Beyond this many the rest is not written down any more. The door goes on as before. */
    fun add(reason: RefusedScan.Reason, afterSequence: Long, ticket: Long?) {
        if (database.refused().count() < MOST) {
            database.refused().insert(RefusedRow(0, afterSequence, reason.name, ticket))
        }
    }

    fun all(): List<RefusedScan> = database.refused().first(MOST).map {
        RefusedScan(
            it.number, it.afterSequence, RefusedScan.Reason.valueOf(it.reason), Optional.ofNullable(it.ticket),
        )
    }

    override fun close() = database.close()

    companion object {
        const val MOST = 20_000
    }
}
