package splittheline.scanner.store

import android.content.Context
import android.database.sqlite.SQLiteDatabaseCorruptException
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory

@Database(
    entities = [
        EnrollmentRow::class,
        JournalRow::class,
        HoldingRow::class,
        AdmissionRow::class,
        RequestRow::class,
        OutgoingRow::class,
        IncomingRow::class,
    ],
    version = 1,
)
abstract class ScannerDatabase : RoomDatabase() {
    abstract fun records(): RecordsDao

    companion object {
        /** There is no destructive migration, so a database of another version is refused as it is. */
        fun open(context: Context, name: String): ScannerDatabase =
            Room.databaseBuilder(context, ScannerDatabase::class.java, name)
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .openHelperFactory(KeepsDamagedFiles)
                .addCallback(
                    object : Callback() {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            TRIGGERS.forEach(db::execSQL)
                        }

                        // Phones differ in what they use for WAL, and many only sync at checkpoints.
                        override fun onOpen(db: SupportSQLiteDatabase) {
                            db.execSQL("PRAGMA synchronous = FULL")
                        }
                    },
                )
                .build()
    }
}

/**
 * Android's answer to a damaged database is to delete it. The next start would then find a new phone,
 * which could join the same event again and admit every ticket a second time. So the file stays as it
 * is, and opening it fails.
 */
private object KeepsDamagedFiles : SupportSQLiteOpenHelper.Factory {
    private val framework = FrameworkSQLiteOpenHelperFactory()

    override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper =
        framework.create(
            SupportSQLiteOpenHelper.Configuration.builder(configuration.context)
                .name(configuration.name)
                .callback(Careful(configuration.callback))
                .build(),
        )

    private class Careful(private val room: SupportSQLiteOpenHelper.Callback) :
        SupportSQLiteOpenHelper.Callback(room.version) {
        override fun onCorruption(db: SupportSQLiteDatabase): Unit =
            throw SQLiteDatabaseCorruptException("the database is damaged")

        override fun onConfigure(db: SupportSQLiteDatabase) = room.onConfigure(db)

        override fun onCreate(db: SupportSQLiteDatabase) = room.onCreate(db)

        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
            room.onUpgrade(db, oldVersion, newVersion)

        override fun onDowngrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
            room.onDowngrade(db, oldVersion, newVersion)

        override fun onOpen(db: SupportSQLiteDatabase) = room.onOpen(db)
    }
}
