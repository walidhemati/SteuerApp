package de.hemati.steuerapp.security

import android.content.Context
import android.util.Base64
import java.security.SecureRandom

/**
 * Provides the 32-byte passphrase used to open the SQLCipher-encrypted Room DB.
 *
 * On first call a cryptographically random 32-byte passphrase is generated,
 * AEAD-encrypted with Tink (master key in Android Keystore) and persisted as
 * Base64 ciphertext. The plaintext passphrase is never written to disk.
 */
object DbPassphraseProvider {

    private const val SECURE_PREFS = "secure_prefs"
    private const val KEY_DB_PASSPHRASE = "db_passphrase"
    private const val PASSPHRASE_BYTES = 32

    private val AAD = "db_passphrase".toByteArray(Charsets.UTF_8)

    /** Returns the raw passphrase bytes for SQLCipher, generating them on first use. */
    @Synchronized
    fun getOrCreate(context: Context): ByteArray {
        val aead = TinkKeyManager.aead(context)
        val prefs = prefs(context)

        prefs.getString(KEY_DB_PASSPHRASE, null)?.let { encoded ->
            val ciphertext = Base64.decode(encoded, Base64.NO_WRAP)
            return aead.decrypt(ciphertext, AAD)
        }

        val passphrase = ByteArray(PASSPHRASE_BYTES).also { SecureRandom().nextBytes(it) }
        val ciphertext = aead.encrypt(passphrase, AAD)
        prefs.edit()
            .putString(KEY_DB_PASSPHRASE, Base64.encodeToString(ciphertext, Base64.NO_WRAP))
            .apply()
        return passphrase
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(SECURE_PREFS, Context.MODE_PRIVATE)
}
