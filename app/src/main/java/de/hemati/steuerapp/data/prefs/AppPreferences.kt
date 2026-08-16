package de.hemati.steuerapp.data.prefs

import android.content.Context

/**
 * Plain (unencrypted) app settings backed by a dedicated `app_prefs`
 * SharedPreferences file.
 *
 * Deliberately NOT stored in `secure_prefs`: that file's documented contract is
 * "ciphertext only" (see [de.hemati.steuerapp.security.ApiKeyStore]), and a UI toggle is
 * not a secret — encrypting it would only obscure which file holds what. It is still
 * wiped by [de.hemati.steuerapp.security.DataWiper], because "Alle Daten löschen" must
 * leave the app in its factory state, AI included.
 *
 * SharedPreferences rather than DataStore because no new third-party dependency may be
 * added; the first read of a prefs file is real disk I/O, so callers must do it off the
 * main thread (see [de.hemati.steuerapp.viewmodel.SettingsViewModel] and
 * [de.hemati.steuerapp.analysis.ReceiptClassificationCoordinator], which both read it on
 * `Dispatchers.IO`).
 */
object AppPreferences {

    /**
     * The local rules engine is the default; the Claude path is strictly opt-in.
     *
     * This is also what an existing install lands on after the upgrade: `app_prefs` is a
     * brand-new file, so `getBoolean` falls through to this default and nobody's receipt
     * text starts leaving the device because they updated the app.
     */
    const val DEFAULT_AI_ENABLED = false

    private const val PREFS = "app_prefs"
    private const val KEY_AI_ENABLED = "ai_enabled"

    /** True when the user explicitly enabled the optional Claude analysis in Settings. */
    fun isAiEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AI_ENABLED, DEFAULT_AI_ENABLED)

    /**
     * Persists the AI opt-in. Uses `commit()` rather than `apply()` because the caller
     * already runs on a background thread and the coordinator may read the flag from a
     * different thread moments later — an in-flight `apply()` would be a race.
     */
    fun setAiEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AI_ENABLED, enabled).commit()
    }

    /** Drops every stored preference, returning the app to [DEFAULT_AI_ENABLED]. */
    fun clear(context: Context) {
        prefs(context).edit().clear().commit()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
