package splittheline.scanner

import java.security.KeyFactory
import java.security.spec.X509EncodedKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import splittheline.core.Fingerprint
import splittheline.core.ProtocolException
import splittheline.core.TransferRequest
import splittheline.core.Venue
import splittheline.scanner.keys.DeviceKey

class DeviceKeyTest {
    @get:Rule val phones = TestPhones()

    @Test
    fun theKeyIsFoundAgainAndNeverReplaced() {
        assertNull(DeviceKey.find(phones.alias(1)))
        val created = DeviceKey.create(phones.alias(1))
        val found = checkNotNull(DeviceKey.find(phones.alias(1)))

        assertArrayEquals(created.public.encoded, found.public.encoded)
        assertNotEquals(
            Fingerprint.of(created.public), Fingerprint.of(DeviceKey.create(phones.alias(2)).public),
        )
    }

    /** Any other verifier only ever sees the public key's encoding, so that is what is used here. */
    @Test
    fun signaturesVerifyWithTheEnrolledKeyAlone() {
        val venue = phones.venue
        repeat(50) {
            val request = TransferRequest.create(
                venue.manifest(), Venue.BLUE_02, Venue.A, Venue.E, ByteArray(16) { i -> i.toByte() },
                phones.signer(Venue.E),
            )
            TransferRequest.decode(request.encoded()).verify(venue.manifest())
        }
        val exported = KeyFactory.getInstance("EC")
            .generatePublic(X509EncodedKeySpec(phones.key(Venue.E).encoded))
        assertEquals(Fingerprint.of(phones.key(Venue.E)), Fingerprint.of(exported))
    }

    @Test
    fun anotherPhonesSignatureIsRefused() {
        val request = TransferRequest.create(
            phones.venue.manifest(), Venue.BLUE_02, Venue.A, Venue.E, ByteArray(16),
            phones.signer(Venue.F),
        )
        val refusal = assertThrows(ProtocolException::class.java) {
            request.verify(phones.venue.manifest())
        }
        assertEquals(ProtocolException.Reason.BAD_SIGNATURE, refusal.reason())
    }

    @Test
    fun thePrivateKeyCannotBeRead() {
        DeviceKey.create(phones.alias(1))
        val store = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        assertNull(store.getKey(phones.alias(1), null).encoded)
        assertTrue(DeviceKey.find(phones.alias(1))!!.protection() in DeviceKey.Protection.entries)
    }
}
