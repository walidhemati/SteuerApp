package de.hemati.steuerapp.security

import android.content.Context
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.StreamingAead
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import com.google.crypto.tink.streamingaead.StreamingAeadConfig

/**
 * Central Tink initialisation and keyset access.
 *
 * All key material is wrapped by a master key held in the hardware-backed
 * Android Keystore (never leaves the device, never persisted in plaintext).
 * The wrapped keysets themselves live in a dedicated SharedPreferences file.
 *
 * Two keysets are maintained:
 *  - AEAD (AES256_GCM)                 -> encrypts small secrets (API key, DB passphrase)
 *  - StreamingAEAD (AES256_GCM_HKDF_4KB) -> encrypts receipt image files on disk
 */
object TinkKeyManager {

    // Android Keystore URI of the master key that wraps our keysets.
    private const val MASTER_KEY_URI = "android-keystore://steuer_master_key"

    // SharedPreferences file that stores the (wrapped) keysets.
    private const val KEYSET_PREFS = "steuer_keysets"

    private const val AEAD_KEYSET_NAME = "aead_keyset"
    private const val STREAMING_KEYSET_NAME = "streaming_keyset"

    @Volatile private var initialised = false

    @Volatile private var aead: Aead? = null
    @Volatile private var streamingAead: StreamingAead? = null

    /** Registers Tink primitives and materialises both keysets. Idempotent. */
    @Synchronized
    fun init(context: Context) {
        if (initialised) return
        AeadConfig.register()
        StreamingAeadConfig.register()

        val appContext = context.applicationContext

        val aeadHandle: KeysetHandle = AndroidKeysetManager.Builder()
            .withSharedPref(appContext, AEAD_KEYSET_NAME, KEYSET_PREFS)
            .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
            .withMasterKeyUri(MASTER_KEY_URI)
            .build()
            .keysetHandle

        val streamingHandle: KeysetHandle = AndroidKeysetManager.Builder()
            .withSharedPref(appContext, STREAMING_KEYSET_NAME, KEYSET_PREFS)
            .withKeyTemplate(KeyTemplates.get("AES256_GCM_HKDF_4KB"))
            .withMasterKeyUri(MASTER_KEY_URI)
            .build()
            .keysetHandle

        aead = aeadHandle.getPrimitive(Aead::class.java)
        streamingAead = streamingHandle.getPrimitive(StreamingAead::class.java)
        initialised = true
    }

    /** AEAD primitive for small secrets. Call [init] first. */
    fun aead(context: Context): Aead {
        if (!initialised) init(context)
        return aead ?: error("TinkKeyManager not initialised")
    }

    /** StreamingAEAD primitive for image files. Call [init] first. */
    fun streamingAead(context: Context): StreamingAead {
        if (!initialised) init(context)
        return streamingAead ?: error("TinkKeyManager not initialised")
    }

    const val MASTER_KEY_URI_PUBLIC = MASTER_KEY_URI
}
