package de.hemati.steuerapp

import android.app.Application
import de.hemati.steuerapp.security.TinkKeyManager

/**
 * Application entry point.
 *
 * On startup we (1) initialise Tink (registers AEAD/StreamingAEAD primitives and
 * materialises the keysets wrapped by the Android Keystore master key) and then
 * (2) wire the [ServiceLocator] singletons. Tink MUST be initialised before the
 * ServiceLocator touches the SQLCipher passphrase or the encrypted API-key store.
 */
class SteuerApp : Application() {

    override fun onCreate() {
        super.onCreate()
        TinkKeyManager.init(this)
        ServiceLocator.init(this)
    }
}
