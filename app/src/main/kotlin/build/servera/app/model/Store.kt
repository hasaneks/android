package build.servera.app.model

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** What the app keeps on this phone. Nothing of it goes into a backup (res/xml/backup.xml). */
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
    private val kept by lazy { Store.context.getSharedPreferences("vault", Context.MODE_PRIVATE) }

    private fun key(): SecretKey {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keys.getKey(KEY, null) as? SecretKey)?.let { return it }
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

    /** Null when there is none, or when the Keystore no longer has the key it was sealed with. */
    @Synchronized
    fun read(name: String): ByteArray? {
        val sealed = kept.getString(name, null)?.let { Base64.decode(it, Base64.NO_WRAP) } ?: return null
        if (sealed.size < 13) return null
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, 12))
                updateAAD(name.toByteArray())
                doFinal(sealed, 12, sealed.size - 12)
            }
        } catch (_: GeneralSecurityException) { null }
    }

    fun delete(name: String) { kept.edit().remove(name).apply() }

    fun token(installation: UUID): String? = read("token-$installation")?.decodeToString()
    fun saveToken(token: String, installation: UUID) = save("token-$installation", token.toByteArray())
    fun deleteToken(installation: UUID) = delete("token-$installation")
}
