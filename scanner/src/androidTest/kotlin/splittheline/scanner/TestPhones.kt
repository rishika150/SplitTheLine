package splittheline.scanner

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import java.security.KeyStore
import java.security.PublicKey
import java.util.UUID
import org.junit.rules.ExternalResource
import splittheline.core.ParityScript
import splittheline.core.RecordSigner
import splittheline.core.Venue
import splittheline.scanner.keys.DeviceKey
import splittheline.scanner.store.RoomScannerStore

/** Several phones inside one, each with a database file and a Keystore key of its own. */
class TestPhones : ExternalResource(), ParityScript.Platform {
    val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val open = mutableMapOf<Int, RoomScannerStore>()
    private val keys = mutableMapOf<Int, DeviceKey>()

    val venue: Venue by lazy { Venue(UUID.randomUUID(), 1_000, 4, 2, 2, ::key) }

    fun database(device: Int) = "test-$device.db"

    fun alias(device: Int) = "test-$device"

    override fun open(device: Int): RoomScannerStore =
        RoomScannerStore(context, database(device)).also { check(open.put(device, it) == null) }

    override fun close(device: Int) = checkNotNull(open.remove(device)).close()

    override fun key(device: Int): PublicKey = deviceKey(device).public

    override fun signer(device: Int): RecordSigner = deviceKey(device).signer

    private fun deviceKey(device: Int) =
        keys.getOrPut(device) { DeviceKey.create(alias(device)) }

    override fun before() = clear()

    override fun after() {
        open.values.forEach(RoomScannerStore::close)
        clear()
    }

    private fun clear() {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        for (device in 1..6) {
            context.deleteDatabase(database(device))
            store.deleteEntry(alias(device))
        }
    }
}
