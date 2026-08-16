package de.hemati.steuerapp.security

import android.content.Context
import java.io.File

/**
 * Irreversibly wipes all app data: encrypted receipt images, the encrypted
 * database, and all three SharedPreferences files (secrets, Tink keysets and the
 * plain app settings).
 *
 * Backing the Settings screen 'Alle Daten löschen' action. Because the Tink
 * keysets are destroyed, any residual ciphertext becomes undecryptable.
 *
 * [APP_PREFS] is not a secret, but it must be wiped anyway: leaving the AI opt-in behind
 * would mean a "fully wiped" app silently resumes sending receipt text to Anthropic on
 * the next capture, and the Settings screen's post-wipe "AI aus" state would be a lie.
 */
object DataWiper {

    private const val SECURE_PREFS = "secure_prefs"
    private const val KEYSET_PREFS = "steuer_keysets"

    /** Plain settings file owned by [de.hemati.steuerapp.data.prefs.AppPreferences]. */
    private const val APP_PREFS = "app_prefs"
    private const val DB_NAME = "steuer.db"

    /** Deletes every piece of persisted app state. */
    fun wipeAll(context: Context) {
        val appContext = context.applicationContext

        // 1. Encrypted receipt images.
        File(appContext.filesDir, ImageCrypto.RECEIPTS_DIR).deleteRecursively()

        // 2. SQLCipher database files (main + -wal / -shm / -journal side files).
        val dbFile = appContext.getDatabasePath(DB_NAME)
        deleteDbFamily(dbFile)

        // 3. Secrets, Tink keysets and app settings. Clear contents, then delete the xml.
        clearAndDeletePrefs(appContext, SECURE_PREFS)
        clearAndDeletePrefs(appContext, KEYSET_PREFS)
        clearAndDeletePrefs(appContext, APP_PREFS)
    }

    private fun deleteDbFamily(dbFile: File) {
        val parent = dbFile.parentFile ?: return
        val base = dbFile.name
        listOf(base, "$base-wal", "$base-shm", "$base-journal").forEach { name ->
            File(parent, name).takeIf { it.exists() }?.delete()
        }
    }

    private fun clearAndDeletePrefs(context: Context, name: String) {
        context.getSharedPreferences(name, Context.MODE_PRIVATE)
            .edit().clear().commit()
        // Remove the underlying prefs xml so no ciphertext residue remains.
        File(File(context.filesDir.parentFile, "shared_prefs"), "$name.xml")
            .takeIf { it.exists() }?.delete()
    }
}
