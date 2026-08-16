package de.hemati.steuerapp.security

// SECURITY NOTE — Claude API key handling:
// NEVER hardcode the Claude/Anthropic API key in source, and never commit it to
// version control. The key is entered once by the user in the Settings screen and
// is stored ONLY as Tink-AEAD ciphertext (Base64) in SharedPreferences; the AEAD
// key that protects it is itself wrapped by the hardware-backed Android Keystore.
//
// Shipping any API key inside a distributed APK is fundamentally insecure (an APK
// can be decompiled). It is tolerated here ONLY because this is a personal,
// single-user, sideloaded app that never leaves the owner's own device. Do not
// reuse this pattern for a multi-user or store-distributed application.

import android.content.Context
import android.util.Base64

/**
 * Encrypted store for the Claude API key. No plaintext key is ever written to disk.
 */
object ApiKeyStore {

    private const val SECURE_PREFS = "secure_prefs"
    private const val KEY_CLAUDE_API = "claude_api_key"

    // Associated data binds the ciphertext to its purpose (context binding).
    private val AAD = "claude_api_key".toByteArray(Charsets.UTF_8)

    /** Encrypts and persists the API key. Overwrites any existing value. */
    fun save(context: Context, key: String) {
        val aead = TinkKeyManager.aead(context)
        val ciphertext = aead.encrypt(key.toByteArray(Charsets.UTF_8), AAD)
        val encoded = Base64.encodeToString(ciphertext, Base64.NO_WRAP)
        prefs(context).edit().putString(KEY_CLAUDE_API, encoded).apply()
    }

    /** Returns the decrypted API key, or null if none stored / decryption fails. */
    fun load(context: Context): String? {
        val encoded = prefs(context).getString(KEY_CLAUDE_API, null) ?: return null
        return try {
            val ciphertext = Base64.decode(encoded, Base64.NO_WRAP)
            val plain = TinkKeyManager.aead(context).decrypt(ciphertext, AAD)
            String(plain, Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }

    /** True if an API key is currently stored. */
    fun hasKey(context: Context): Boolean = prefs(context).contains(KEY_CLAUDE_API)

    /** Removes the stored API key. */
    fun clear(context: Context) {
        prefs(context).edit().remove(KEY_CLAUDE_API).apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(SECURE_PREFS, Context.MODE_PRIVATE)
}
