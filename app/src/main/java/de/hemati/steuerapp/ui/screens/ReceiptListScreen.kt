package de.hemati.steuerapp.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import de.hemati.steuerapp.R
import de.hemati.steuerapp.data.db.ReceiptEntity
import de.hemati.steuerapp.data.model.VerdictSource
import de.hemati.steuerapp.viewmodel.ReceiptViewModel
import java.text.NumberFormat
import java.util.Locale

/**
 * Screen (2): list of stored receipts.
 *
 * Collects the reactive [ReceiptViewModel.allReceipts] flow, offers a
 * client-side year filter over the distinct taxYear values, and renders each
 * receipt as a tappable card. The FAB starts a new capture.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReceiptListScreen(
    onCaptureClick: () -> Unit,
    onReceiptClick: (Long) -> Unit,
    onProfileClick: () -> Unit,
    onTaxReturnClick: () -> Unit,
    onSettingsClick: () -> Unit,
    viewModel: ReceiptViewModel = viewModel(factory = ReceiptViewModel.factory()),
) {
    val receipts by viewModel.allReceipts.collectAsState(initial = emptyList())

    var selectedYear by remember { mutableStateOf<Int?>(null) }
    var filterMenuOpen by remember { mutableStateOf(false) }

    val years = remember(receipts) {
        receipts.map { it.taxYear }.distinct().sortedDescending()
    }
    // Drop a stale filter if that year no longer has any receipts.
    val activeYear = selectedYear?.takeIf { it in years }
    val visible = remember(receipts, activeYear) {
        activeYear?.let { y -> receipts.filter { it.taxYear == y } } ?: receipts
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.title_receipt_list)) },
                actions = {
                    IconButton(onClick = { filterMenuOpen = true }) {
                        Icon(
                            Icons.Filled.FilterList,
                            contentDescription = stringResource(R.string.filter_jahr),
                        )
                    }
                    DropdownMenu(
                        expanded = filterMenuOpen,
                        onDismissRequest = { filterMenuOpen = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.filter_alle_jahre)) },
                            onClick = {
                                selectedYear = null
                                filterMenuOpen = false
                            },
                        )
                        years.forEach { year ->
                            DropdownMenuItem(
                                text = { Text(year.toString()) },
                                onClick = {
                                    selectedYear = year
                                    filterMenuOpen = false
                                },
                            )
                        }
                    }
                    IconButton(onClick = onProfileClick) {
                        Icon(
                            Icons.Filled.Person,
                            contentDescription = stringResource(R.string.title_tax_profile),
                        )
                    }
                    IconButton(onClick = onTaxReturnClick) {
                        Icon(
                            Icons.Filled.Description,
                            contentDescription = stringResource(R.string.title_tax_return),
                        )
                    }
                    IconButton(onClick = onSettingsClick) {
                        Icon(
                            Icons.Filled.Settings,
                            contentDescription = stringResource(R.string.title_settings),
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onCaptureClick) {
                Icon(
                    Icons.Filled.Add,
                    contentDescription = stringResource(R.string.beleg_aufnehmen),
                )
            }
        },
    ) { innerPadding ->
        if (visible.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.liste_leer),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(items = visible, key = { it.id }) { receipt ->
                    ReceiptCard(receipt = receipt, onClick = { onReceiptClick(receipt.id) })
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReceiptCard(receipt: ReceiptEntity, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = receipt.vendor,
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = formatCentsEuro(receipt.grossAmountCents),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = receipt.date,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                AssistChip(
                    onClick = onClick,
                    label = { Text(receipt.category.displayName) },
                )
                Spacer(Modifier.width(12.dp))
                // Provenance travels with every row, so a list scan never leaves the user
                // guessing whether a verdict came from the offline rules or from Claude.
                Text(
                    text = verdictSourceShortLabel(receipt.verdictSource),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(12.dp))
                DeductibleBadge(deductible = receipt.deductible)
            }
        }
    }
}

@Composable
private fun DeductibleBadge(deductible: Boolean) {
    val label: String
    val color = if (deductible) {
        label = stringResource(R.string.abzugsfaehig_ja)
        MaterialTheme.colorScheme.primary
    } else {
        label = stringResource(R.string.abzugsfaehig_nein)
        MaterialTheme.colorScheme.error
    }
    val mark = if (deductible) "✓" else "✗"
    Text(
        text = "$mark $label",
        style = MaterialTheme.typography.labelLarge,
        color = color,
    )
}

/** Formats integer cents as a German euro string, e.g. 12345L → "123,45 €". */
internal fun formatCentsEuro(cents: Long): String =
    NumberFormat.getCurrencyInstance(Locale.GERMANY).format(cents / 100.0)

/**
 * Full German name of the engine behind a verdict, for the detail and capture cards.
 *
 * Lives here beside [formatCentsEuro] for the same reason: it is shared verbatim by
 * several screens and there is no separate presentation layer to hold it.
 */
@Composable
internal fun verdictSourceLabel(source: VerdictSource): String = stringResource(
    when (source) {
        VerdictSource.LOCAL -> R.string.quelle_lokal
        VerdictSource.AI -> R.string.quelle_ki
        VerdictSource.MANUAL -> R.string.quelle_manuell
    },
)

/** Terse form of [verdictSourceLabel] for the list rows ("lokal erkannt", "mit KI geprüft"). */
@Composable
internal fun verdictSourceShortLabel(source: VerdictSource): String = stringResource(
    when (source) {
        VerdictSource.LOCAL -> R.string.quelle_kurz_lokal
        VerdictSource.AI -> R.string.quelle_kurz_ki
        VerdictSource.MANUAL -> R.string.quelle_kurz_manuell
    },
)
