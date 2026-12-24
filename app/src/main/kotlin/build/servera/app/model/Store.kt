package build.servera.app.model

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import java.util.UUID
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** What the app keeps on this phone. Nothing of it goes into a backup (res/xml/extraction.xml). */
object Store {
    lateinit var context: Context
        private set
    lateinit var settings: SharedPreferences
        private set

    fun open(context: Context) {
        this.context = context.applicationContext
        settings = this.context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    }
}

/**
 * Secrets, each sealed with a key that never leaves the phone's Keystore: the device tokens, one for each
 * installation, and the key notifications are sealed to.
 */
object Vault {
    private const val KEY = "build.servera.vault"
    private const val TRIES = 3
    private val kept by lazy { Store.context.getSharedPreferences("vault", Context.MODE_PRIVATE) }

    /** The key there is. Reading never makes one: it would take the place of one that is only out of reach. */
    private fun there(): SecretKey? = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(KEY, null) as? SecretKey

    private fun key(): SecretKey {
        there()?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build(),
            )
            generateKey()
        }
    }

    @Synchronized
    fun save(name: String, secret: ByteArray) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()); updateAAD(name.toByteArray()) }
        val sealed = cipher.iv + cipher.doFinal(secret)
        check(kept.edit().putString(name, Base64.encodeToString(sealed, Base64.NO_WRAP)).commit()) { "The token could not be kept on this phone." }
    }

    /** Whether there is one, whether or not it can be opened now. */
    fun holds(name: String): Boolean = kept.contains(name)

    /** Null when there is none, or when it cannot be opened: the Keystore lost the key it was sealed with, or fails, which it is given a moment to get over. */
    @Synchronized
    fun read(name: String): ByteArray? {
        val sealed = kept.getString(name, null)?.let { Base64.decode(it, Base64.NO_WRAP) } ?: return null
        if (sealed.size < 13) return null
        repeat(TRIES) { n ->
            if (n > 0) Thread.sleep(60)
            try { return open(name, sealed) } catch (_: AEADBadTagException) { return null } catch (_: GeneralSecurityException) { } catch (_: ProviderException) { }
        }
        return null
    }

    private fun open(name: String, sealed: ByteArray): ByteArray? =
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, there() ?: return null, GCMParameterSpec(128, sealed, 0, 12))
            updateAAD(name.toByteArray())
            doFinal(sealed, 12, sealed.size - 12)
        }

    fun delete(name: String) { kept.edit().remove(name).apply() }

    fun token(installation: UUID): String? = read("token-$installation")?.decodeToString()
    fun holdsToken(installation: UUID): Boolean = holds("token-$installation")
    fun saveToken(token: String, installation: UUID) = save("token-$installation", token.toByteArray())
    fun deleteToken(installation: UUID) = delete("token-$installation")
}
