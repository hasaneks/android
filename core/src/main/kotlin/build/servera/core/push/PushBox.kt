package build.servera.core.push

import org.bouncycastle.crypto.InvalidCipherTextException
import org.bouncycastle.crypto.hpke.HPKE
import java.security.SecureRandom
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters

/**
 * Opens notifications (ADR 0077 in servera-build/servera). For each installation it notifies, the phone makes an
 * X25519 key pair; the installation seals each notification to the public half with HPKE (RFC 9180), and whoever
 * carries it reads nothing.
 */
object PushBox {
    /** HPKE's info string; the server uses the same one. */
    private val info = "servera push v1".toByteArray()
    private const val KEY = 32
    private const val TAG = 16

    private fun suite() = HPKE(HPKE.mode_base, HPKE.kem_X25519_SHA256, HPKE.kdf_HKDF_SHA256, HPKE.aead_CHACHA20_POLY1305)

    /** A new private key, as it is kept. */
    fun makeKey(): ByteArray = X25519PrivateKeyParameters(SecureRandom()).encoded
    fun publicKey(of: ByteArray): ByteArray = X25519PrivateKeyParameters(of).generatePublicKey().encoded

    /** What was sealed: the encapsulated key, then the ciphertext. Null when it does not open with this key. */
    fun open(sealed: ByteArray, key: ByteArray): ByteArray? = open(sealed, key, info, byteArrayOf())

    internal fun open(sealed: ByteArray, key: ByteArray, info: ByteArray, aad: ByteArray): ByteArray? {
        if (sealed.size < KEY + TAG) return null
        return try {
            val suite = suite()
            val pair = suite.deserializePrivateKey(key, publicKey(key))
            suite.setupBaseR(sealed.copyOfRange(0, KEY), pair, info).open(aad, sealed.copyOfRange(KEY, sealed.size))
        } catch (_: InvalidCipherTextException) { null } catch (_: IllegalArgumentException) { null } catch (_: IllegalStateException) { null }
    }

    /** Seals as an installation does: for the tests, and for a debug build's own trial. */
    fun seal(plain: ByteArray, publicKey: ByteArray): ByteArray {
        val suite = suite()
        val sender = suite.setupBaseS(suite.deserializePublicKey(publicKey), info)
        return sender.encapsulation + sender.seal(byteArrayOf(), plain)
    }
}
