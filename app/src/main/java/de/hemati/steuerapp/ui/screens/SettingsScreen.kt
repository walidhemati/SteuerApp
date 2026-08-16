package de.hemati.steuerapp.ui.screens

import android.app.Activity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.viewmodel.compose.viewModel
import de.hemati.steuerapp.R
import de.hemati.steuerapp.viewmodel.SettingsViewModel

/** Opacity of the API-key section while AI is off — present but clearly inactive. */
private const val DISABLED_ALPHA = 0.45f

/**
 * Screen (6): Settings.
 *
 * Sections:
 *  1. KI-Unterstützung — the opt-in switch for the optional Claude analysis. OFF by
 *     default; with it off the app classifies receipts entirely offline. This section
 *     comes first because everything below it only matters once it is on.
 *  2. Claude API key — masked entry ([PasswordVisualTransformation]); the stored
 *     key is never displayed back, only a "gespeichert (verschlüsselt)" status.
 *     Save encrypts via ApiKeyStore (Tink + Keystore); Löschen clears it.
 *     Rendered visibly subordinate to (1): dimmed and non-editable while AI is off,
 *     because a key is then genuinely irrelevant. Löschen stays enabled regardless —
 *     removing a stored secret must never require enabling a feature first.
 *  3. Privacy note — OCR and classification on-device; receipt TEXT is sent only with
 *     (1) enabled, and the image never.
 *  4. "Alle Daten löschen" — confirm dialog → DataWiper.wipeAll, then finishAffinity
 *     so the user relaunches into a clean state (open DB/keyset handles are dropped).
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onNavigateBack: () -> Unit,
    viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.factory()),
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current

    var keyInput by remember { mutableStateOf("") }
    var showWipeDialog by remember { mutableStateOf(false) }

    // After a wipe, end the task so a fresh launch rebuilds clean stores.
    LaunchedEffect(state.wiped) {
        if (state.wiped) {
            (context as? Activity)?.finishAffinity()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.title_settings)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .padding(16.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            // ---------- 1. Optional AI assistance (off by default) ----------
            Text(
                text = stringResource(R.string.ai_unterstuetzung_titel),
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.ai_unterstuetzung_aktivieren),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.ai_unterstuetzung_hinweis),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                // Driven from the ViewModel state ONLY, never a local `remember`: the
                // persisted flag is the single source of truth, so a failed or slow write
                // can never leave the switch showing something the pipeline does not do.
                Switch(
                    checked = state.aiEnabled,
                    onCheckedChange = viewModel::setAiEnabled,
                )
            }

            Spacer(Modifier.height(24.dp))

            // ---------- 2. Claude API key (subordinate to the switch above) ----------
            // Dimmed and non-editable while AI is off: with the local engine doing the
            // work, a key is not "missing", it is simply irrelevant.
            Column(modifier = Modifier.alpha(if (state.aiEnabled) 1f else DISABLED_ALPHA)) {
                Text(
                    text = stringResource(R.string.claude_api_key),
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(
                        when {
                            !state.aiEnabled -> R.string.ai_unterstuetzung_aus_hinweis
                            state.hasApiKey -> R.string.claude_api_key_gespeichert
                            else -> R.string.claude_api_key_fehlt
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (state.aiEnabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = keyInput,
                    onValueChange = { keyInput = it },
                    label = { Text(stringResource(R.string.claude_api_key_hint)) },
                    singleLine = true,
                    enabled = state.aiEnabled,
                    // Mask the key on-screen; the Password keyboard type suppresses
                    // autocorrect/suggestions and the field is never prefilled from
                    // (nor read back into) any store — the entered text is cleared
                    // after Save and the plaintext key is never surfaced again.
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(8.dp))
            // The button row sits OUTSIDE the dimmed block: Löschen stays genuinely
            // actionable while AI is off, and dimming it would advertise otherwise.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        viewModel.saveApiKey(keyInput)
                        keyInput = ""
                    },
                    enabled = state.aiEnabled && keyInput.isNotBlank(),
                ) {
                    Text(stringResource(R.string.speichern))
                }
                // Deliberately NOT gated on aiEnabled: deleting a stored secret must
                // never require switching a feature on first.
                OutlinedButton(
                    onClick = {
                        viewModel.clearApiKey()
                        keyInput = ""
                    },
                    enabled = state.hasApiKey,
                ) {
                    Text(stringResource(R.string.loeschen))
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.api_key_helper),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.alpha(if (state.aiEnabled) 1f else DISABLED_ALPHA),
            )

            Spacer(Modifier.height(24.dp))

            // ---------- 3. Privacy note ----------
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.datenschutz_titel),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.datenschutz_hinweis),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            Spacer(Modifier.height(24.dp))

            // ---------- 4. Wipe all data ----------
            Button(
                onClick = { showWipeDialog = true },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.alle_daten_loeschen))
            }
        }
    }

    if (showWipeDialog) {
        AlertDialog(
            onDismissRequest = { showWipeDialog = false },
            title = { Text(stringResource(R.string.daten_loeschen_titel)) },
            text = { Text(stringResource(R.string.daten_loeschen_hinweis)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showWipeDialog = false
                        viewModel.wipeAllData()
                    },
                ) {
                    Text(stringResource(R.string.alle_daten_loeschen))
                }
            },
            dismissButton = {
                TextButton(onClick = { showWipeDialog = false }) {
                    Text(stringResource(R.string.abbrechen))
                }
            },
        )
    }
}
