package de.hemati.steuerapp.ui.screens

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import de.hemati.steuerapp.R
import de.hemati.steuerapp.data.model.DeductionCategory
import de.hemati.steuerapp.tax.DeadlineKind
import de.hemati.steuerapp.tax.FilingDeadlines
import de.hemati.steuerapp.tax.TaxReturnSummary
import de.hemati.steuerapp.viewmodel.TaxReturnUiState
import de.hemati.steuerapp.viewmodel.TaxReturnViewModel
import java.io.File
import java.time.LocalDate
import java.util.Calendar

/** FileProvider authority — must match the provider declared in AndroidManifest. */
private const val FILE_PROVIDER_AUTHORITY = "de.hemati.steuerapp.fileprovider"

/**
 * Screen (5): "Steuererklärung erstellen".
 *
 * Year selector + a big action button. On success shows the per-category totals,
 * the Werbungskosten/Pauschbetrag verdict and the Mein-ELSTER mapping, and offers
 * to open/share the generated PDF through a [FileProvider] content URI (never a
 * raw file:// path).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaxReturnScreen(
    onNavigateBack: () -> Unit,
    onOpenDocuments: (Int) -> Unit,
    viewModel: TaxReturnViewModel = viewModel(factory = TaxReturnViewModel.factory()),
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current

    val currentYear = remember { Calendar.getInstance().get(Calendar.YEAR) }
    // Offer the last few years; default to the previous year (typical filing year).
    val years = remember(currentYear) { (currentYear downTo currentYear - 5).toList() }
    var selectedYear by remember { mutableIntStateOf(currentYear - 1) }
    var yearMenuExpanded by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.title_tax_return)) },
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
            Text(
                text = stringResource(R.string.tax_return_intro),
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(16.dp))

            // ---------- Year selector ----------
            ExposedDropdownMenuBox(
                expanded = yearMenuExpanded,
                onExpandedChange = { yearMenuExpanded = it },
            ) {
                OutlinedTextField(
                    value = selectedYear.toString(),
                    onValueChange = {},
                    readOnly = true,
                    label = { Text(stringResource(R.string.tax_return_year)) },
                    trailingIcon = {
                        ExposedDropdownMenuDefaults.TrailingIcon(expanded = yearMenuExpanded)
                    },
                    modifier = Modifier
                        .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                        .fillMaxWidth(),
                )
                ExposedDropdownMenu(
                    expanded = yearMenuExpanded,
                    onDismissRequest = { yearMenuExpanded = false },
                ) {
                    years.forEach { year ->
                        DropdownMenuItem(
                            text = { Text(year.toString()) },
                            onClick = {
                                selectedYear = year
                                yearMenuExpanded = false
                                viewModel.reset()
                            },
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // ---------- Big action button ----------
            Button(
                onClick = { viewModel.create(selectedYear) },
                enabled = state !is TaxReturnUiState.Loading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
            ) {
                Text(
                    text = stringResource(R.string.steuererklaerung_erstellen),
                    style = MaterialTheme.typography.titleMedium,
                )
            }

            Spacer(Modifier.height(8.dp))

            // Reachable before generating anything: "must I file, and what do I need"
            // are the questions that come before collecting a single receipt.
            OutlinedButton(
                onClick = { onOpenDocuments(selectedYear) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.unterlagen_oeffnen))
            }

            Spacer(Modifier.height(16.dp))

            when (val s = state) {
                is TaxReturnUiState.Idle -> Unit

                is TaxReturnUiState.Loading -> {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Spacer(Modifier.height(8.dp))
                            Text(stringResource(R.string.tax_return_wird_erstellt))
                        }
                    }
                }

                is TaxReturnUiState.Error -> {
                    Text(
                        text = stringResource(R.string.tax_return_fehler),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                is TaxReturnUiState.Done -> {
                    ResultSection(
                        summary = s.summary,
                        onShare = { openOrSharePdf(context, s.pdf) },
                        onRegenerate = { viewModel.create(selectedYear) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ResultSection(
    summary: TaxReturnSummary,
    onShare: () -> Unit,
    onRegenerate: () -> Unit,
) {
    Text(
        text = stringResource(R.string.tax_return_fertig, summary.taxYear),
        style = MaterialTheme.typography.titleMedium,
    )
    Spacer(Modifier.height(12.dp))

    // Per-category totals.
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            summary.perCategory.values.forEach { total ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = total.category.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = formatEuro(total.deductibleCents),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                total.appliedRule?.let { rule ->
                    Text(
                        text = rule.paragraph +
                            (rule.ratePercent?.let { r -> " · $r%" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
            HorizontalDivider()
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.tax_return_summe_einkommen),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = formatEuro(summary.totalIncomeDeductionCents),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            // §35a credits are a different unit and are shown separately — see
            // TaxEffect. Never present a combined figure.
            if (summary.totalTaxCreditCents > 0L) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.tax_return_summe_steuerermaessigung),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = formatEuro(summary.totalTaxCreditCents),
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
            }
            if (summary.commuteAllowanceCents > 0L) {
                BreakdownRow(
                    labelRes = R.string.tax_return_pendelpauschale,
                    cents = summary.commuteAllowanceCents,
                )
            }
            if (summary.homeOfficeAllowanceCents > 0L) {
                BreakdownRow(
                    labelRes = R.string.tax_return_homeoffice,
                    cents = summary.homeOfficeAllowanceCents,
                )
            }
            if (summary.unionDuesCents > 0L) {
                BreakdownRow(
                    labelRes = R.string.tax_return_gewerkschaft,
                    cents = summary.unionDuesCents,
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.tax_return_hinweis_einheiten),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (summary.commuteAllowanceCents <= 0L) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.tax_return_hinweis_pendeln_fehlt),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (summary.commuteMayHitPublicTransportCap) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.tax_return_hinweis_pendeln_cap),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (summary.commuteAndHomeOfficeImplausible) {
                Warning(R.string.homeoffice_pendeln_unplausibel)
            }
            if (summary.unionDuesAdditionalToPauschbetrag) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.tax_return_gewerkschaft_zusatz_2026),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (summary.taxCreditsAssumeFullInvoiceIsLabour) {
                Warning(R.string.tax_return_hinweis_35a_brutto)
            }
            // Only worth saying when at least one receipt DID carry a labour figure —
            // otherwise the warning above already covers the whole category.
            if (summary.labourCostReceiptCount > 0) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(
                        R.string.tax_return_35a_arbeitskosten,
                        summary.labourCostReceiptCount,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (summary.gwgOverLimitCount > 0) {
                Warning(R.string.tax_return_gwg_hinweis)
            }
            if (!summary.ruleYearIsExact) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(
                        R.string.tax_return_hinweis_regeljahr,
                        summary.taxYear,
                        summary.ruleYearUsed,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(
                    if (summary.worthItemizing) R.string.tax_return_lohnt_sich
                    else R.string.tax_return_lohnt_nicht,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }

    Spacer(Modifier.height(12.dp))

    // ---------- What the deductions are actually worth, in euros ----------
    SavingCard(summary)

    // ---------- §33 zumutbare Belastung, when that category is present ----------
    if (summary.perCategory.containsKey(DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN)) {
        Spacer(Modifier.height(12.dp))
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = stringResource(R.string.tax_return_zumutbar_titel),
                    style = MaterialTheme.typography.titleSmall,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = summary.zumutbareBelastung?.explanation
                        ?: stringResource(R.string.tax_return_zumutbar_fehlt),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (summary.zumutbareBelastung == null) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }

    // ---------- Filing deadlines for this assessment year ----------
    Spacer(Modifier.height(12.dp))
    DeadlineCard(summary.taxYear)

    Spacer(Modifier.height(12.dp))

    // Mein-ELSTER mapping.
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.tax_return_elster_titel),
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(Modifier.height(8.dp))
            summary.perCategory.values
                .filter { it.anlage != null && it.deductibleCents > 0L }
                .forEach { total ->
                    Text(
                        text = "${total.category.displayName}: " +
                            "${formatEuro(total.deductibleCents)} → " +
                            (total.anlage?.anlageName ?: ""),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    total.anlage?.hint?.let { hint ->
                        Text(
                            text = hint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                }
        }
    }

    Spacer(Modifier.height(12.dp))
    Text(
        text = stringResource(R.string.tax_return_disclaimer),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Spacer(Modifier.height(16.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onShare, modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.tax_return_pdf_teilen))
        }
        OutlinedButton(onClick = onRegenerate) {
            Text(stringResource(R.string.tax_return_erneut))
        }
    }
}

/**
 * The euro value of the collected deductions — the answer to the only question the
 * user actually has.
 *
 * Two figures are added here that the rest of the app is careful never to add: the
 * income-deduction saving and the §35a credit. That is legitimate only because the
 * first has been run through the §32a tariff and is therefore already euros of tax,
 * exactly like the second. The explanatory text says so, so nobody reads the card as
 * licence to add the raw deduction sums above it.
 *
 * When no income is recorded the card states that plainly instead of disappearing:
 * a silently absent number reads as "nothing to gain".
 */
@Composable
private fun SavingCard(summary: TaxReturnSummary) {
    val saving = summary.estimatedIncomeTaxSavingCents
    val total = summary.estimatedTotalSavingCents

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.tax_return_ersparnis_titel),
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(Modifier.height(8.dp))

            if (saving == null || total == null) {
                Text(
                    text = stringResource(R.string.tax_return_ersparnis_fehlt),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                return@Column
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.tax_return_summe),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = formatEuro(total),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.height(8.dp))

            // An income under the Grundfreibetrag means the deductions cannot save
            // anything — say why rather than showing a bare 0,00 €.
            if (total == 0L) {
                Text(
                    text = stringResource(R.string.tax_return_ersparnis_null),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(8.dp))
            }

            // §35a reduces the assessed tax and never below zero, so part of a large
            // credit can simply be lost. The engine already excluded it from the
            // total; without this line the user would see a §35a figure above and a
            // smaller total below with no explanation for the gap.
            val unusable = summary.unusableTaxCreditCents ?: 0L
            if (unusable > 0L) {
                Text(
                    text = stringResource(
                        R.string.tax_return_ermaessigung_unnutzbar,
                        formatEuro(unusable),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(8.dp))
            }

            summary.burdenWithoutDeductions?.let { burden ->
                Text(
                    text = stringResource(
                        R.string.tax_return_grenzsteuersatz,
                        formatRate(burden.marginalRateBasisPoints),
                        formatRate(burden.averageRateBasisPoints),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(
                        R.string.tax_return_ersparnis_aufschluesselung,
                        formatEuro(burden.incomeTaxCents),
                        formatEuro(burden.solidaritySurchargeCents),
                        formatEuro(burden.churchTaxCents),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
            }

            Text(
                text = stringResource(R.string.tax_return_ersparnis_hinweis),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The three statutory filing deadlines for [taxYear] with days remaining.
 *
 * `LocalDate.now()` is read here, at the UI edge, rather than inside
 * [FilingDeadlines] — that module takes "today" as a parameter precisely so its
 * date arithmetic stays unit-testable.
 */
@Composable
internal fun DeadlineCard(taxYear: Int) {
    val today = remember { LocalDate.now() }
    val deadlines = remember(taxYear) { FilingDeadlines.forTaxYear(taxYear) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.tax_return_fristen_titel),
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(Modifier.height(8.dp))
            deadlines.forEach { deadline ->
                val expired = FilingDeadlines.isExpired(deadline, today)
                val days = FilingDeadlines.daysRemaining(deadline, today)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(deadlineLabel(deadline.kind)),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = FilingDeadlines.germanDate(deadline.date),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Text(
                    text = deadline.paragraph + " · " + when {
                        expired -> stringResource(R.string.frist_abgelaufen)
                        days == 0L -> stringResource(R.string.frist_heute)
                        else -> stringResource(R.string.frist_verbleibend, days)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (expired) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                Spacer(Modifier.height(8.dp))
            }
            Text(
                text = stringResource(R.string.frist_feiertag_hinweis),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.frist_verspaetung_hinweis),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

internal fun deadlineLabel(kind: DeadlineKind): Int = when (kind) {
    DeadlineKind.SELF_FILED -> R.string.frist_selbst
    DeadlineKind.WITH_ADVISOR -> R.string.frist_berater
    DeadlineKind.VOLUNTARY -> R.string.frist_freiwillig
}

/** A muted label/amount line under the two headline totals. */
@Composable
private fun BreakdownRow(labelRes: Int, cents: Long) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = formatEuro(cents),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** An error-coloured caveat line. The screen now carries six of them. */
@Composable
private fun Warning(textRes: Int) {
    Spacer(Modifier.height(4.dp))
    Text(
        text = stringResource(textRes),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
    )
}

/**
 * Wraps [pdf] in a [FileProvider] content URI and launches a chooser offering
 * both view (ACTION_VIEW) and share (ACTION_SEND) targets. A content:// URI with
 * a temporary read grant is used so no file:// path leaks across app boundaries.
 */
private fun openOrSharePdf(context: android.content.Context, pdf: File) {
    val uri = FileProvider.getUriForFile(context, FILE_PROVIDER_AUTHORITY, pdf)

    val viewIntent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "application/pdf")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "application/pdf"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    val chooser = Intent.createChooser(
        viewIntent,
        context.getString(R.string.tax_return_teilen_chooser),
    ).apply {
        putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(sendIntent))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(chooser)
}

/** Basis points → German percentage, e.g. 4200 → "42,0 %". */
private fun formatRate(basisPoints: Int): String =
    "%d,%d %%".format(basisPoints / 100, (basisPoints % 100) / 10)

/** German Euro formatting for on-screen totals (integer cents → "1.230,00 €"). */
private fun formatEuro(cents: Long): String {
    val euros = cents / 100
    val rem = (cents % 100).toInt()
    val eurosStr = euros.toString()
        .reversed()
        .chunked(3)
        .joinToString(".")
        .reversed()
    return "%s,%02d €".format(eurosStr, rem)
}
