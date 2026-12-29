package splittheline.scanner.store

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import splittheline.core.scanner.CommitUncertainException
import splittheline.core.scanner.ScannerStore
import splittheline.core.scanner.ScannerStore.Work
import splittheline.core.scanner.StoreException

/**
 * One device's records in one Room database.
 *
 * Write transactions begin with `BEGIN IMMEDIATE`, which takes SQLite's writer lock before anything is
 * read. After a commit that failed the database is closed, which rolls back whatever had not been
 * committed. Whoever asks next is answered from a newly opened file.
 */
class RoomScannerStore(private val context: Context, private val name: String) :
    ScannerStore, AutoCloseable {
    private var open: ScannerDatabase? = null

    @Synchronized
    override fun <T> write(work: Work<T>): T = transaction(work, ::requireDurable)

    @Synchronized
    override fun <T> read(work: Work<T>): T = transaction(work) {}

    @Synchronized
    override fun close() {
        val database = open
        open = null
        try {
            database?.close()
        } catch (e: RuntimeException) {
            throw StoreException("cannot close the store", e)
        }
    }

    private fun <T> transaction(work: Work<T>, check: (SupportSQLiteDatabase) -> Unit): T {
        val sql: SupportSQLiteDatabase
        val transaction: RoomTransaction
        try {
            val database = open ?: ScannerDatabase.open(context, name).also { open = it }
            sql = database.openHelper.writableDatabase
            transaction = RoomTransaction(database.records())
            sql.beginTransactionNonExclusive()
        } catch (e: RuntimeException) {
            throw abandon(StoreException("cannot start a transaction", e))
        }
        val result: T
        try {
            check(sql)
            result = work.run(transaction)
            transaction.requireIntact()
        } catch (failure: Throwable) {
            rollBack(sql, failure)
            throw if (failure is NotDurableException) abandon(failure) else failure
        }
        try {
            sql.setTransactionSuccessful()
            sql.endTransaction()
        } catch (e: RuntimeException) {
            // Android does not say whether SQLite had already written it.
            throw abandon(CommitUncertainException("the commit may have taken effect", e))
        }
        return result
    }

    /**
     * Ending a transaction that was not marked as successful rolls it back. That comes before closing,
     * because Android leaves a database locked that is closed in the middle of a transaction.
     */
    private fun rollBack(sql: SupportSQLiteDatabase, failure: Throwable) {
        try {
            sql.endTransaction()
        } catch (e: RuntimeException) {
            abandon(failure).addSuppressed(e)
        }
    }

    private fun <E : Throwable> abandon(failure: E): E {
        try {
            close()
        } catch (e: StoreException) {
            failure.addSuppressed(e)
        }
        return failure
    }

    /** A setting that did not take effect raises no error, so every writer is asked what applies. */
    private fun requireDurable(sql: SupportSQLiteDatabase) {
        for ((setting, expected) in REQUIRED) {
            val actual = try {
                sql.query("PRAGMA $setting").use { if (it.moveToFirst()) it.getString(0) else null }
            } catch (e: RuntimeException) {
                throw NotDurableException("cannot read $setting", e)
            }
            if (actual != expected) {
                throw NotDurableException("$setting is $actual and not $expected")
            }
        }
    }

    private class NotDurableException(message: String, cause: Exception? = null) :
        StoreException(message, cause)

    private companion object {
        val REQUIRED = mapOf("journal_mode" to "wal", "synchronous" to "2", "foreign_keys" to "1")
    }
}
