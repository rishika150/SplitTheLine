package splittheline.scanner

import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.util.Optional
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import splittheline.core.Bytes
import splittheline.core.Fingerprint
import splittheline.core.SignedManifest
import splittheline.core.TransferRequest
import splittheline.core.UsedBitmap
import splittheline.core.Venue
import splittheline.core.Venue.A
import splittheline.core.Venue.BLUE_02
import splittheline.core.Venue.E
import splittheline.core.scanner.Command
import splittheline.core.scanner.CommitUncertainException
import splittheline.core.scanner.Decision
import splittheline.core.scanner.Enrollment
import splittheline.core.scanner.Holding
import splittheline.core.scanner.NonceSource
import splittheline.core.scanner.Outcome
import splittheline.core.scanner.Phase
import splittheline.core.scanner.RecoveryException
import splittheline.core.scanner.Scanner
import splittheline.core.scanner.ScannerStore
import splittheline.core.scanner.ScannerStore.Work
import splittheline.core.scanner.StoreException
import splittheline.core.scanner.StoreTransaction
import splittheline.scanner.store.RoomScannerStore

/** What the engine relies on from its storage, on this phone's own SQLite. */
class RoomScannerStoreTest {
    @get:Rule val phones = TestPhones()

    private lateinit var store: RoomScannerStore
    private val causes = mutableListOf<Exception>()
    private val file: File get() = phones.context.getDatabasePath(phones.database(A))

    @Before
    fun openStore() {
        store = phones.open(A)
    }

    @Test
    fun everyWriterIsWalWithFullSync() {
        repeat(3) {
            store.write { }
            assertEquals("wal", settingInStore("journal_mode"))
            assertEquals("2", settingInStore("synchronous"))
            assertEquals("1", settingInStore("foreign_keys"))
            reopen()
        }
    }

    @Test
    fun aWriterThatIsNotDurableIsRefused() {
        store.write { }
        sql { execSQL("PRAGMA synchronous = NORMAL") }

        val failure = assertThrows(StoreException::class.java) { store.write { error("must not run") } }
        assertTrue(failure !is CommitUncertainException)
        // It was closed, so the next one starts with the right settings again.
        store.write { }
    }

    @Test
    fun whateverThrowsStoresNothing() {
        store.write { it.insertHolding(HOLDING) }
        assertThrows(IllegalStateException::class.java) {
            store.write<Unit> {
                it.updateHolding(HOLDING, Holding(BLUE_02, false, UsedBitmap.empty(), 2))
                error("after the change")
            }
        }
        assertEquals(listOf(HOLDING), store.read(StoreTransaction::holdings))
        reopen()
        assertEquals(listOf(HOLDING), store.read(StoreTransaction::holdings))
    }

    /** Otherwise the rest of the transaction would be committed without the part that failed. */
    @Test
    fun aFailureThatIsSwallowedStillStoresNothing() {
        assertThrows(StoreException::class.java) {
            store.write {
                it.insertHolding(HOLDING)
                runCatching { it.insertHolding(HOLDING) }
            }
        }
        assertEquals(emptyList<Holding>(), store.read(StoreTransaction::holdings))
    }

    @Test
    fun aKeyIsUsedOnceAndAnOutdatedChangeIsRefused() {
        val request = TransferRequest.create(
            phones.venue.manifest(), BLUE_02, A, E, ByteArray(16), phones.signer(E),
        )
        store.write {
            it.insertHolding(HOLDING)
            it.insertRequest(request)
            it.updateHolding(HOLDING, Holding(BLUE_02, true, UsedBitmap.empty().with(19), 2))
        }
        for (change in listOf<(StoreTransaction) -> Unit>(
            { it.insertHolding(HOLDING) },
            { it.insertRequest(request) },
            { it.updateHolding(HOLDING, Holding(BLUE_02, false, UsedBitmap.empty(), 2)) },
            { it.insertAdmission(145, 1) },
        )) {
            assertThrows(StoreException::class.java) { store.write(Work { tx -> change(tx) }) }
        }
        assertArrayEquals(
            request.encoded(), store.read { it.request(BLUE_02, A) }.get().encoded(),
        )
    }

    @Test
    fun nothingCanBeTakenBackInTheDatabaseItself() {
        val scanner = joined()
        assertEquals(Outcome.ADMITTED, admit(scanner, 145))
        val request = requestOfE()
        assertEquals(Outcome.EXPORTED, scanner.execute(Command.Export(request)).outcome())
        val before = scanner.snapshot()

        for (attack in listOf(
            "UPDATE holding SET live = 1 WHERE ticket_group = 1",
            "DELETE FROM holding",
            "UPDATE holding SET used = zeroblob(15) WHERE ticket_group = 0",
            "UPDATE holding SET live = 2 WHERE ticket_group = 0",
            "UPDATE journal SET body = x'00'",
            "DELETE FROM journal",
            "DELETE FROM admission",
            "UPDATE admission SET ticket = 999",
            "UPDATE outgoing_grant SET envelope = x'00'",
            "DELETE FROM outgoing_grant",
            "DELETE FROM enrollment",
            "INSERT INTO enrollment (id, device, manifest, phase) VALUES (2, 1, x'00', 'READY')",
            "UPDATE enrollment SET phase = 'CLOSED'",
            "INSERT INTO holding (ticket_group, live, used, version) VALUES (7, 1, x'00', 1)",
        )) {
            assertThrows(attack, RuntimeException::class.java) { sql { execSQL(attack) } }
        }
        assertEquals(before, scanner.snapshot())
    }

    /** A deferred foreign key is only checked by COMMIT, so here COMMIT itself fails. */
    @Test
    fun aCommitThatFailsIsUncertainAndStoresNothing() {
        store.write { it.insertHolding(HOLDING) }
        val failure = assertThrows(StoreException::class.java) {
            store.write {
                sql { execSQL("PRAGMA defer_foreign_keys = ON") }
                it.insertAdmission(145, 99)
            }
        }
        assertTrue(failure.toString(), failure is CommitUncertainException)
        assertFalse(store.read { it.isAdmitted(145) })
        store.write { it.updateHolding(HOLDING, Holding(BLUE_02, true, UsedBitmap.empty(), 2)) }
    }

    @Test
    fun aFailedCommitNeverAdmits() {
        val scanner = joined(
            object : ScannerStore by store {
                private var writes = 0

                override fun <T> write(work: Work<T>): T = store.write {
                    if (++writes == 2) sql { execSQL("PRAGMA defer_foreign_keys = ON") }
                    work.run(it).also { _ ->
                        if (writes == 2) it.insertAdmission(999, 99)
                    }
                }
            },
        )
        assertEquals(Outcome.STORAGE_FAILURE, admit(scanner, 145))
        assertTrue(causes.any { it is CommitUncertainException })
        assertEquals(Outcome.ADMITTED, admit(scanner, 145))
        assertEquals(Outcome.ALREADY_ADMITTED, admit(scanner, 145))
    }

    @Test
    fun aFullStorageNeverAdmits() {
        val scanner = joined()
        val request = requestOfE()
        // SQLite raises this to the present size, so there is room only in pages that are half empty.
        onWriter("max_page_count = 1")
        var admitted = 0L
        while (admit(scanner, admitted + 1) == Outcome.ADMITTED) admitted++
        assertTrue("$admitted tickets fitted", admitted < 125)
        val before = scanner.snapshot()

        assertEquals(Outcome.STORAGE_FAILURE, admit(scanner, admitted + 1))
        assertEquals(Outcome.STORAGE_FAILURE, scanner.execute(Command.Export(request)).outcome())
        assertEquals(before, scanner.snapshot())
        reopen()
        assertEquals(Outcome.ADMITTED, admit(scanner(store), admitted + 1))
    }

    /** Android deletes a damaged database unless it is told not to, and the phone would start anew. */
    @Test
    fun aDamagedDatabaseIsKeptAndRefused() {
        joined()
        phones.close(A)
        File(file.path + "-wal").delete()
        val damaged = file.readBytes().also { it.fill(0x5A, 16) }
        file.writeBytes(damaged)

        store = phones.open(A)
        repeat(2) {
            assertThrows(RecoveryException::class.java) { scanner(store) }
            assertEquals(Outcome.STORAGE_FAILURE, enroll(store).outcome())
        }
        assertArrayEquals(damaged, file.readBytes())
    }

    @Test
    fun aDatabaseOfAnotherVersionIsKeptAndRefused() {
        joined()
        sql { version = 7 }
        reopen()
        assertThrows(RecoveryException::class.java) { scanner(store) }
        assertEquals(Outcome.STORAGE_FAILURE, enroll(store).outcome())
        phones.close(A)
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { database ->
            assertEquals(7, database.version)
            database.rawQuery("SELECT count(*) FROM journal", null).use {
                it.moveToFirst()
                assertEquals(2, it.getInt(0))
            }
        }
        store = phones.open(A)
    }

    /** Two stores on one file, as if the app ran twice. No lock in Kotlin is between them. */
    @Test
    fun competingScansAdmitOnce() {
        joined()
        RoomScannerStore(phones.context, phones.database(A)).use { second ->
            val scanners = listOf(scanner(store), scanner(second))
            val pool = Executors.newFixedThreadPool(scanners.size)
            try {
                for (ticket in 1L..25L) {
                    val start = CyclicBarrier(scanners.size)
                    val copy = phones.venue.ticket(ticket)
                    val outcomes = scanners.map { scanner ->
                        pool.submit(
                            Callable {
                                start.await()
                                scanner.execute(Command.Admit(copy)).outcome()
                            },
                        )
                    }.map { it.get() }
                    assertEquals(
                        "ticket $ticket", setOf(Outcome.ADMITTED, Outcome.ALREADY_ADMITTED),
                        outcomes.toSet(),
                    )
                }
            } finally {
                pool.shutdownNow()
            }
        }
    }

    /** Either the grant carries the ticket as used, or the scan is refused. */
    @Test
    fun aScanAndAReleaseAtOnceNeverBothCount() {
        joined()
        val request = requestOfE()
        RoomScannerStore(phones.context, phones.database(A)).use { second ->
            val start = CyclicBarrier(2)
            val pool = Executors.newFixedThreadPool(2)
            try {
                val scan = pool.submit(Callable { start.await(); admit(scanner(store), 145) })
                val release = pool.submit(
                    Callable { start.await(); scanner(second).execute(Command.Export(request)) },
                )
                assertEquals(Outcome.EXPORTED, release.get().outcome())
                val used = scanner(store).snapshot().group(BLUE_02).get().used().get()
                when (val outcome = scan.get()) {
                    Outcome.ADMITTED -> assertTrue(used.isUsed(19))
                    Outcome.TRANSFER_PENDING -> assertFalse(used.isUsed(19))
                    else -> throw AssertionError(outcome)
                }
            } finally {
                pool.shutdownNow()
            }
        }
    }

    @Test
    fun anEventIsJoinedOnce() {
        joined()
        assertEquals(Outcome.ALREADY_ENROLLED, enroll(store).outcome())
        val other = Venue(java.util.UUID.randomUUID(), 1_000, 4, 2, 2, phones::key)
        assertEquals(
            Outcome.OTHER_ENROLLMENT,
            Scanner.enroll(
                store, other.signedManifest().toByteArray(), Venue.issuerKey(), A, phones.key(A), ::failed,
            ).outcome(),
        )
        val saved = store.read { it.enrollment() }.get()
        assertEquals(Fingerprint.of(phones.venue.manifest()), Fingerprint.of(saved.manifest().manifest()))
        assertThrows(StoreException::class.java) {
            store.write {
                it.insertEnrollment(
                    Enrollment(
                        SignedManifest.decode(phones.venue.signedManifest().toByteArray()),
                        A, Phase.READY, Optional.empty(),
                    ),
                )
            }
        }
    }

    private fun joined(storage: ScannerStore = store): Scanner {
        assertEquals(Outcome.ENROLLED, enroll(storage).outcome())
        val scanner = scanner(store)
        assertEquals(Outcome.OPENED, scanner.execute(Command.Start(phones.venue.start())).outcome())
        return if (storage === store) scanner else scanner(storage)
    }

    private fun enroll(storage: ScannerStore): Decision = Scanner.enroll(
        storage, phones.venue.signedManifest().toByteArray(), Venue.issuerKey(), A, phones.key(A), ::failed,
    )

    private fun scanner(storage: ScannerStore): Scanner =
        Scanner.open(storage, phones.signer(A), NonceSource.secure(), ::failed)

    private fun failed(@Suppress("unused") failure: Outcome, cause: Exception) {
        causes += cause
    }

    private fun admit(scanner: Scanner, ticket: Long): Outcome =
        scanner.execute(Command.Admit(phones.venue.ticket(ticket))).outcome()

    private fun requestOfE(): Bytes = Bytes.of(
        TransferRequest.create(
            phones.venue.manifest(), BLUE_02, A, E, ByteArray(16), phones.signer(E),
        ).encoded(),
    )

    private fun reopen() {
        phones.close(A)
        store = phones.open(A)
    }

    /** The very connection that the store writes with. */
    private fun sql(use: SQLiteDatabase.() -> Unit) = store.onFrameworkDatabase(use)

    private fun settingInStore(name: String): String? = onWriter(name)

    /** Outside of a transaction Android would run this on a connection that only reads. */
    private fun onWriter(pragma: String): String? {
        var value: String? = null
        sql {
            beginTransactionNonExclusive()
            try {
                rawQuery("PRAGMA $pragma", null).use { if (it.moveToFirst()) value = it.getString(0) }
                setTransactionSuccessful()
            } finally {
                endTransaction()
            }
        }
        return value
    }

    private companion object {
        val HOLDING = Holding(BLUE_02, true, UsedBitmap.empty(), 1)
    }
}

/** Reaches into the store on purpose. The app has no way to do this. */
private fun RoomScannerStore.onFrameworkDatabase(use: SQLiteDatabase.() -> Unit) {
    val database = RoomScannerStore::class.java.getDeclaredField("open")
        .apply { isAccessible = true }.get(this) as splittheline.scanner.store.ScannerDatabase
    val support = database.openHelper.writableDatabase
    val delegate = support.javaClass.getDeclaredField("delegate").apply { isAccessible = true }
    (delegate.get(support) as SQLiteDatabase).use()
}
