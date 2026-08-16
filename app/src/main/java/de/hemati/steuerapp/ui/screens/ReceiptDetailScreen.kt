package de.hemati.steuerapp.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import de.hemati.steuerapp.R
import de.hemati.steuerapp.data.db.ReceiptEntity
import de.hemati.steuerapp.data.model.TaxEffect
import de.hemati.steuerapp.viewmodel.ReceiptViewModel
import kotlinx.coroutines.launch

/**
 * Screen (3): detail view for one receipt.
 *
 * The encrypted image is decrypted OFF the main thread in the ViewModel
 * (`ReceiptViewModel.decryptImage` → [de.hemati.steuerapp.security.ImageCrypto.decryptFromFile]
 * → `BitmapFactory` → the [Bitmap] shown via [Image]); the plaintext lives only
 * in the in-memory bitmap held in state and is NEVER cached back to disk.
 *
 * Shows every stored field plus the eligibility verdict card (provenance, deductible
 * flag, category displayName, citedParagraph, confidence %, reason) and editable
 * notes. Delete removes both the DB row and the encrypted image file.
 *
 * The provenance row is not decoration: a receipt kept for years must still say whether
 * the offline rules engine or Claude produced its verdict, because the two confidences
 * are not comparable.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReceiptDetailScreen(
    receiptId: Long,
    onNavigateBack: () -> Unit,
    viewModel: ReceiptViewModel = viewModel(factory = ReceiptViewModel.factory()),
) {
    var receipt by remember { mutableStateOf<ReceiptEntity?>(null) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var notesText by remember { mutableStateOf("") }
    // Held in whole euros, like every other money input in the app.
    var labourText by remember { mutableStateOf("") }
    var showDeleteDialog by remember { mutableStateOf(false) }

    val snackbarHost = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val savedMsg = stringResource(R.string.notiz_gespeichert)
    val labourSavedMsg = stringResource(R.string.arbeitskosten_gespeichert)

    // Load metadata, then decrypt the image. Decryption runs on Dispatchers.IO
    // inside the ViewModel; plaintext bytes never touch disk.
    LaunchedEffect(receiptId) {
        val loaded = viewModel.getById(receiptId)
        receipt = loaded
        notesText = loaded?.notes.orEmpty()
        labourText = loaded?.labourCostCents?.let { (it / 100L).toString() }.orEmpty()
        bitmap = loaded?.let { viewModel.decryptImage(it) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.title_receipt_detail)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.abbrechen),
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showDeleteDialog = true }) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = stringResource(R.string.loeschen),
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHost) },
    ) { innerPadding ->
        val current = receipt
        if (current == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // --- Receipt image (decrypted, in-memory only) ---
            ReceiptImage(bitmap)

            // --- Core fields ---
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    FieldRow(stringResource(R.string.feld_haendler), current.vendor)
                    FieldRow(stringResource(R.string.feld_datum), current.date)
                    FieldRow(
                        stringResource(R.string.feld_bruttobetrag),
                        formatCentsEuro(current.grossAmountCents),
                    )
                    current.vatAmountCents?.let {
                        FieldRow(stringResource(R.string.feld_umsatzsteuer), formatCentsEuro(it))
                    }
                    FieldRow(
                        stringResource(R.string.feld_kategorie),
                        current.category.displayName,
                    )
                    FieldRow(
                        stringResource(R.string.feld_steuerjahr),
                        current.taxYear.toString(),
                    )
                }
            }

            // --- Eligibility verdict ---
            VerdictCard(current)

            // --- §35a labour share: only meaningful where §35a applies at all ---
            // On a Werbungskosten or Sonderausgaben receipt there is no labour/material
            // distinction to make, so the field would be noise there.
            if (current.category.effect == TaxEffect.TAX_CREDIT) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = stringResource(R.string.feld_arbeitskosten),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.arbeitskosten_hinweis),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = labourText,
                            onValueChange = { labourText = it.filter(Char::isDigit).take(9) },
                            label = { Text(stringResource(R.string.feld_arbeitskosten)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        val enteredCents = labourText.toLongOrNull()?.times(100L)
                        val tooHigh = enteredCents != null &&
                            enteredCents > current.grossAmountCents
                        if (tooHigh) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = stringResource(R.string.arbeitskosten_ueber_brutto),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = {
                                viewModel.updateLabourCost(current, enteredCents)
                                receipt = current.copy(
                                    labourCostCents = enteredCents
                                        ?.coerceIn(0L, current.grossAmountCents),
                                )
                                scope.launch { snackbarHost.showSnackbar(labourSavedMsg) }
                            },
                            enabled = !tooHigh,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.speichern))
                        }
                    }
                }
            }

            // --- Editable notes ---
            OutlinedTextField(
                value = notesText,
                onValueChange = { notesText = it },
                label = { Text(stringResource(R.string.feld_notizen)) },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
            )
            OutlinedButton(
                onClick = {
                    viewModel.updateNotes(current, notesText)
                    receipt = current.copy(notes = notesText.ifBlank { null })
                    scope.launch { snackbarHost.showSnackbar(savedMsg) }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.speichern))
            }
        }
    }

    if (showDeleteDialog) {
        val toDelete = receipt
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text(stringResource(R.string.loeschen)) },
            text = { Text(stringResource(R.string.beleg_geloescht)) },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteDialog = false
                    if (toDelete != null) {
                        // Removes the DB row AND the encrypted image file.
                        viewModel.delete(toDelete)
                    }
                    onNavigateBack()
                }) {
                    Text(stringResource(R.string.loeschen))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text(stringResource(R.string.abbrechen))
                }
            },
        )
    }
}

@Composable
private fun ReceiptImage(bitmap: Bitmap?) {
    Card(modifier = Modifier.fillMaxWidth()) {
        if (bitmap == null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 160.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        } else {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = stringResource(R.string.beleg_bild),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
                contentScale = ContentScale.Fit,
            )
        }
    }
}

@Composable
private fun VerdictCard(receipt: ReceiptEntity) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.einschaetzung_titel),
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(12.dp))

            // Directly under the title: a stored verdict is only interpretable once you
            // know which engine produced it (offline rules cap out at 90 % confidence,
            // Claude self-reports).
            FieldRow(
                stringResource(R.string.quelle_titel),
                verdictSourceLabel(receipt.verdictSource),
            )

            val deductibleLabel = if (receipt.deductible) {
                "✓ " + stringResource(R.string.abzugsfaehig_ja)
            } else {
                "✗ " + stringResource(R.string.abzugsfaehig_nein)
            }
            FieldRow(stringResource(R.string.feld_abzugsfaehig), deductibleLabel)
            FieldRow(stringResource(R.string.feld_kategorie), receipt.category.displayName)
            receipt.citedParagraph?.let {
                FieldRow(stringResource(R.string.feld_paragraph), it)
            }

            receipt.confidence?.let { c ->
                Spacer(Modifier.height(8.dp))
                val clamped = c.coerceIn(0f, 1f)
                val pct = (clamped * 100).toInt()
                Text(
                    text = stringResource(R.string.feld_konfidenz) + ": $pct %",
                    style = MaterialTheme.typography.bodyMedium,
                )
                LinearProgressIndicator(
                    progress = { clamped },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                )
                Text(
                    text = stringResource(R.string.konfidenz_erklaerung),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            receipt.reason?.let {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.feld_begruendung),
                    style = MaterialTheme.typography.labelLarge,
                )
                Text(text = it, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun FieldRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
