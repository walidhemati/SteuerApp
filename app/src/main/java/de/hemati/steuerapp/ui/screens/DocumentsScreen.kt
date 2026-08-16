package de.hemati.steuerapp.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.hemati.steuerapp.R
import de.hemati.steuerapp.tax.ChecklistItem
import de.hemati.steuerapp.tax.DocumentChecklist
import de.hemati.steuerapp.tax.FilingObligationInput
import de.hemati.steuerapp.tax.MandatoryFilingCheck

/**
 * Screen (6): "Unterlagen & Fristen".
 *
 * Answers the two questions that come before any receipt: must I file at all, and
 * what do I have to gather? Both come from the Steuerberater-side rules in
 * [MandatoryFilingCheck] and [DocumentChecklist].
 *
 * The obligation quick-check is deliberately NOT persisted. Its inputs are
 * year-specific facts (which benefits were drawn, which tax-class combination
 * applied) that would go stale silently in the database and then answer a legal
 * question wrongly; recomputing them each visit costs the user four taps.
 *
 * @param taxYear the assessment year the deadlines and the Grundfreibetrag
 *   comparison apply to — passed in rather than derived here, so this screen and
 *   the tax-return screen can never disagree about which year is being discussed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentsScreen(
    taxYear: Int,
    onNavigateBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.title_unterlagen)) },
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
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.unterlagen_intro),
                style = MaterialTheme.typography.bodyMedium,
            )

            ObligationCard(taxYear)

            DeadlineCard(taxYear)

            VaStCard()

            ChecklistCard()

            Text(
                text = stringResource(R.string.tax_return_disclaimer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The Pflichtveranlagung quick check.
 *
 * The two amount fields appear only once their trigger is ticked: asking for a
 * benefit amount from someone who drew no benefits is how a form gets abandoned,
 * and the amounts are what decide the 410 € and Grundfreibetrag thresholds.
 */
@Composable
private fun ObligationCard(taxYear: Int) {
    var profitIncome by remember { mutableStateOf(false) }
    var multipleEmployers by remember { mutableStateOf(false) }
    var taxClassCombo by remember { mutableStateOf(false) }
    var wageReplacement by remember { mutableStateOf(false) }
    var wageReplacementEuro by remember { mutableStateOf("") }
    var elstamAllowance by remember { mutableStateOf(false) }
    var rentalIncome by remember { mutableStateOf(false) }
    var pensioner by remember { mutableStateOf(false) }
    var pensionEuro by remember { mutableStateOf("") }

    val obligation = MandatoryFilingCheck.evaluate(
        input = FilingObligationInput(
            hasProfitIncome = profitIncome,
            multipleEmployersSimultaneously = multipleEmployers,
            taxClassCombinationIiiVOrIvWithFactor = taxClassCombo,
            wageReplacementBenefitsCents =
                if (wageReplacement) euroToCents(wageReplacementEuro) else 0L,
            individualAllowanceInElstam = elstamAllowance,
            hasRentalIncome = rentalIncome,
            isPensioner = pensioner,
            pensionerIncomeCents = if (pensioner) euroToCents(pensionEuro) else 0L,
        ),
        taxYear = taxYear,
    )

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.pflicht_titel),
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.pflicht_intro),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))

            CheckRow(R.string.pflicht_gewinneinkuenfte, profitIncome) { profitIncome = it }
            CheckRow(R.string.pflicht_mehrere_arbeitgeber, multipleEmployers) {
                multipleEmployers = it
            }
            CheckRow(R.string.pflicht_steuerklasse_kombi, taxClassCombo) { taxClassCombo = it }
            CheckRow(R.string.pflicht_lohnersatz, wageReplacement) { wageReplacement = it }
            if (wageReplacement) {
                AmountField(wageReplacementEuro) { wageReplacementEuro = it }
            }
            CheckRow(R.string.pflicht_freibetrag_elstam, elstamAllowance) {
                elstamAllowance = it
            }
            CheckRow(R.string.pflicht_vermietung, rentalIncome) { rentalIncome = it }
            CheckRow(R.string.pflicht_rentner, pensioner) { pensioner = it }
            if (pensioner) {
                AmountField(pensionEuro) { pensionEuro = it }
            }

            Spacer(Modifier.height(8.dp))
            HorizontalDivider()
            Spacer(Modifier.height(8.dp))

            Text(
                text = stringResource(
                    if (obligation.mandatory) R.string.pflicht_ergebnis_ja
                    else R.string.pflicht_ergebnis_nein,
                ),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = if (obligation.mandatory) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                },
            )
            obligation.reasons.forEach { reason ->
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "• $reason",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            obligation.voluntaryNote?.let { note ->
                Spacer(Modifier.height(8.dp))
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** The documents the Finanzamt already holds — the ones nobody has to hunt for. */
@Composable
private fun VaStCard() {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.unterlagen_vast_titel),
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.unterlagen_vast_hinweis),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            DocumentChecklist.vastItems.forEach { item ->
                Text(
                    text = "• ${item.label}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

/** The full checklist, grouped exactly as the Steuerberater source groups it. */
@Composable
private fun ChecklistCard() {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.unterlagen_35a_hinweis),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            Spacer(Modifier.height(12.dp))
            DocumentChecklist.sections.forEachIndexed { index, section ->
                if (index > 0) {
                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(8.dp))
                }
                Text(
                    text = section.title,
                    style = MaterialTheme.typography.titleSmall,
                )
                Spacer(Modifier.height(4.dp))
                section.items.forEach { item -> ChecklistRow(item) }
            }
        }
    }
}

/**
 * One checklist line with its provenance badge.
 *
 * The badges carry the actual message: "liegt dem Finanzamt vor" means do not go
 * looking for it, "erledigt diese App" means the receipt scanner already has it.
 * Everything without a badge is work the user still has to do.
 */
@Composable
private fun ChecklistRow(item: ChecklistItem) {
    Spacer(Modifier.height(6.dp))
    Text(
        text = "• ${item.label}",
        style = MaterialTheme.typography.bodyMedium,
    )
    val badge = when {
        item.availableViaVaSt -> R.string.unterlagen_badge_vast
        item.collectedByThisApp -> R.string.unterlagen_badge_app
        else -> null
    }
    badge?.let {
        Text(
            text = stringResource(it),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 12.dp),
        )
    }
    item.sourceNote?.let { note ->
        Text(
            text = note,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 12.dp),
        )
    }
}

/**
 * A checkbox whose LABEL is part of the hit target.
 *
 * The whole row toggles, matching the radio groups on the profile screen. With the
 * click only on the box itself these labels are multi-line legal sentences next to a
 * 48 dp square — the obvious thing to tap does nothing, and the user concludes the
 * question is broken rather than that they missed.
 */
@Composable
private fun CheckRow(labelRes: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(
                value = checked,
                role = Role.Checkbox,
                onValueChange = onChange,
            )
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // null onCheckedChange: the Row owns the toggle, so the box must not be a
        // second, independent click target with its own ripple.
        Checkbox(checked = checked, onCheckedChange = null)
        Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

@Composable
private fun AmountField(value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.filter(Char::isDigit).take(9)) },
        label = { Text(stringResource(R.string.betrag_euro)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, bottom = 4.dp),
    )
}

/** Whole euros typed by the user → integer cents. Blank or junk becomes 0. */
private fun euroToCents(text: String): Long = (text.toLongOrNull() ?: 0L) * 100L
