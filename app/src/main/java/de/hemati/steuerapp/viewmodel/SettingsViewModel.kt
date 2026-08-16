package de.hemati.steuerapp.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import de.hemati.steuerapp.ServiceLocator
import de.hemati.steuerapp.data.prefs.AppPreferences
import de.hemati.steuerapp.security.ApiKeyStore
import de.hemati.steuerapp.security.DataWiper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * UI state for the Settings screen.
 *
 * NOTE: the plaintext API key is intentionally NOT part of this state — it is
 * never held in the ViewModel nor displayed back to the user. Only [hasApiKey]
 * (whether a key is stored) is exposed.
 */
data class SettingsUiState(
    /**
     * false = offline local rules engine only, which is both the default and the state
     * shown before the (asynchronous) first read of `app_prefs` completes. Erring toward
     * "AI off" while loading means the screen never briefly claims data is being sent.
     */
    val aiEnabled: Boolean = AppPreferences.DEFAULT_AI_ENABLED,
    val hasApiKey: Boolean = false,
    val wiped: Boolean = false,
)

/**
 * Backs [de.hemati.steuerapp.ui.screens.SettingsScreen].
 *
 * Uses the application [Context] (from [ServiceLocator]) to reach the encrypted
 * [ApiKeyStore] and the [DataWiper]. The key is written through the Tink-backed
 * store and never read back into the UI.
 */
class SettingsViewModel(
    private val appContext: Context,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        refreshKeyStatus()
        // `app_prefs` is a cold file on first touch — real disk I/O that would trip
        // StrictMode on the main thread, unlike the already-warm secure_prefs.
        viewModelScope.launch {
            val enabled = withContext(Dispatchers.IO) { AppPreferences.isAiEnabled(appContext) }
            _uiState.update { it.copy(aiEnabled = enabled) }
        }
    }

    private fun refreshKeyStatus() {
        _uiState.update { it.copy(hasApiKey = ApiKeyStore.hasKey(appContext)) }
    }

    /**
     * Flips the optional AI analysis. The state is updated optimistically so the Switch
     * does not lag behind the thumb, then the flag is written on [Dispatchers.IO].
     *
     * There is no failure path worth surfacing: a SharedPreferences write that fails
     * leaves the app on the safe side of the toggle (AI off, everything still works).
     */
    fun setAiEnabled(enabled: Boolean) {
        _uiState.update { it.copy(aiEnabled = enabled) }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { AppPreferences.setAiEnabled(appContext, enabled) }
        }
    }

    /** Encrypts and persists a non-blank key, then refreshes the status flag. */
    fun saveApiKey(key: String) {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { ApiKeyStore.save(appContext, trimmed) }
            refreshKeyStatus()
        }
    }

    /** Removes the stored key. */
    fun clearApiKey() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { ApiKeyStore.clear(appContext) }
            refreshKeyStatus()
        }
    }

    /**
     * Irreversibly wipes all app data via [DataWiper.wipeAll] (encrypted images,
     * SQLCipher DB, secrets + Tink keysets + app preferences), then flags
     * [SettingsUiState.wiped] so the screen can prompt the user to close/restart the app.
     *
     * [DataWiper] already clears `app_prefs`; the explicit [AppPreferences.clear] here is
     * not redundant defence but the guarantee that the state reported below is true even
     * if the wiper's file list ever drifts.
     */
    fun wipeAllData() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                DataWiper.wipeAll(appContext)
                AppPreferences.clear(appContext)
            }
            _uiState.update {
                it.copy(
                    wiped = true,
                    hasApiKey = false,
                    aiEnabled = AppPreferences.DEFAULT_AI_ENABLED,
                )
            }
        }
    }

    companion object {
        /** ViewModel factory wired from [ServiceLocator] (no DI framework). */
        fun factory(): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return SettingsViewModel(ServiceLocator.applicationContext) as T
            }
        }
    }
}
