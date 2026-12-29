package splittheline.scanner.keys

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.PublicKey
import java.security.spec.ECGenParameterSpec
import splittheline.core.RecordSigner

/**
 * This phone's signing key. The private half stays inside the Android Keystore, which signs with it and
 * never gives it out. It is not tied to the screen lock: removing the lock would then destroy the key,
 * and with it every lane this phone holds. The app asks for the lock itself before a handover.
 */
class DeviceKey private constructor(val public: PublicKey, private val private: PrivateKey) {
    val signer: RecordSigner = RecordSigner.with(private)

    /** What the phone says about where the key is kept. Emulators have no secure hardware. */
    fun protection(): Protection {
        val info = KeyFactory.getInstance(private.algorithm, PROVIDER)
            .getKeySpec(private, KeyInfo::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return when (info.securityLevel) {
                KeyProperties.SECURITY_LEVEL_STRONGBOX,
                KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT,
                KeyProperties.SECURITY_LEVEL_UNKNOWN_SECURE,
                -> Protection.HARDWARE
                else -> Protection.SOFTWARE
            }
        }
        @Suppress("DEPRECATION")
        return if (info.isInsideSecureHardware) Protection.HARDWARE else Protection.SOFTWARE
    }

    enum class Protection { HARDWARE, SOFTWARE }

    companion object {
        private const val PROVIDER = "AndroidKeyStore"

        /** Null if there is none. A missing key is never replaced silently. */
        @Throws(GeneralSecurityException::class)
        fun find(alias: String): DeviceKey? {
            val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
            val certificate = store.getCertificate(alias) ?: return null
            val private = store.getKey(alias, null) as? PrivateKey ?: return null
            return DeviceKey(certificate.publicKey, private)
        }

        @Throws(GeneralSecurityException::class)
        fun create(alias: String): DeviceKey {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, PROVIDER).apply {
                initialize(
                    KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                        .setDigests(KeyProperties.DIGEST_SHA256)
                        .build(),
                )
                generateKeyPair()
            }
            return find(alias) ?: throw GeneralSecurityException("the new key is missing")
        }
    }
}
