package de.hemati.steuerapp.ui.screens

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import de.hemati.steuerapp.R
import de.hemati.steuerapp.data.db.MaritalStatus
import de.hemati.steuerapp.data.db.TaxpayerType
import de.hemati.steuerapp.tax.Bundesland
import de.hemati.steuerapp.viewmodel.TaxProfileViewModel

/**
 * Screen (4): tax-profile setup.
 *
 * Steuerklasse (I–VI) dropdown, taxpayer-type radio group, and marital-status
 * dropdown. Prefilled from any existing profile; Speichern upserts the fixed
 * single row (id == 1) and pops back with a confirmation snackbar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaxProfileScreen(
    onNavigateBack: () -> Unit,
    viewModel: TaxProfileViewModel = viewModel(factory = TaxProfileViewModel.factory()),
) {
    val state by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val savedMsg = stringResource(R.string.profil_gespeichert)

    // Show confirmation then return to the previous screen.
    LaunchedEffect(state.saved) {
        if (state.saved) {
            snackbarHostState.showSnackbar(savedMsg)
            onNavigateBack()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.title_tax_profile)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .padding(16.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            // --- Steuerklasse dropdown (I–VI, stored 1..6) ---
            Text(
                text = stringResource(R.string.steuerklasse),
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(8.dp))
            SteuerklasseDropdown(
                value = state.steuerklasse,
                onValueChange = viewModel::onSteuerklasseChange,
            )

            Spacer(Modifier.height(24.dp))

            // --- Taxpayer type radio group ---
            Text(
                text = stringResource(R.string.steuerpflichtiger_typ),
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(4.dp))
            TaxpayerType.entries.forEach { type ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(
                            selected = state.taxpayerType == type,
                            onClick = { viewModel.onTaxpayerTypeChange(type) },
                        )
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = state.taxpayerType == type,
                        onClick = { viewModel.onTaxpayerTypeChange(type) },
                    )
                    Text(
                        text = stringResource(taxpayerTypeLabel(type)),
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }

            Spacer(Modifier.height(24.dp))

            // --- Marital status dropdown ---
            Text(
                text = stringResource(R.string.familienstand),
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(8.dp))
            MaritalStatusDropdown(
                value = state.maritalStatus,
                onValueChange = viewModel::onMaritalStatusChange,
            )
            // "verheiratet" is taken to mean Zusammenveranlagung, which is the
            // common case but not the only one — say so rather than quietly
            // applying the splitting tariff to someone assessed individually.
            if (state.maritalStatus == MaritalStatus.MARRIED) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.familienstand_splitting_hinweis),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(24.dp))

            // --- Commute (Entfernungspauschale) ---
            // For most employees this is the largest Werbungskosten item; without
            // it the Pauschbetrag comparison on the summary screen is misleading.
            Text(
                text = stringResource(R.string.pendeln_titel),
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.pendeln_hinweis),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = state.commuteOneWayKm,
                onValueChange = viewModel::onCommuteKmChange,
                label = { Text(stringResource(R.string.pendeln_km)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = state.commuteDaysPerYear,
                onValueChange = viewModel::onCommuteDaysChange,
                label = { Text(stringResource(R.string.pendeln_tage)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            if (state.commuteIncomplete) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.pendeln_unvollstaendig),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Spacer(Modifier.height(24.dp))

            // --- Home office (§4 Abs. 5 Satz 1 Nr. 6c EStG) ---
            SectionHeader(R.string.homeoffice_titel, R.string.homeoffice_hinweis)
            OutlinedTextField(
                value = state.homeOfficeDaysPerYear,
                onValueChange = viewModel::onHomeOfficeDaysChange,
                label = { Text(stringResource(R.string.homeoffice_tage)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            // Only one of commute/home office may be claimed per calendar day, so a
            // sum beyond a plausible working year means one figure counts days twice.
            if (state.commuteHomeOfficeImplausible) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.homeoffice_pendeln_unplausibel),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Spacer(Modifier.height(24.dp))

            // --- Union / professional association dues ---
            SectionHeader(R.string.gewerkschaft_titel, R.string.gewerkschaft_hinweis)
            OutlinedTextField(
                value = state.unionDuesEuro,
                onValueChange = viewModel::onUnionDuesChange,
                label = { Text(stringResource(R.string.gewerkschaft_feld)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(24.dp))

            // --- Taxable income: the input that turns deductions into euros ---
            SectionHeader(R.string.einkommen_titel, R.string.einkommen_hinweis)
            OutlinedTextField(
                value = state.annualTaxableIncomeEuro,
                onValueChange = viewModel::onIncomeChange,
                label = { Text(stringResource(R.string.einkommen_feld)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(24.dp))

            // --- Children: lowers the §33 Abs. 3 zumutbare Belastung ---
            SectionHeader(R.string.kinder_titel, R.string.kinder_hinweis)
            OutlinedTextField(
                value = state.numberOfChildren,
                onValueChange = viewModel::onChildrenChange,
                label = { Text(stringResource(R.string.kinder_anzahl)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(24.dp))

            // --- Bundesland + Kirchensteuer (annex tax on the income tax) ---
            SectionHeader(R.string.bundesland_titel, R.string.bundesland_hinweis)
            BundeslandDropdown(
                value = state.bundesland,
                onValueChange = viewModel::onBundeslandChange,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Switch(
                    checked = state.churchTaxLiable,
                    onCheckedChange = viewModel::onChurchTaxChange,
                )
                Text(
                    text = stringResource(R.string.kirchensteuer_pflichtig),
                    modifier = Modifier.padding(start = 12.dp),
                )
            }

            Spacer(Modifier.height(32.dp))

            Button(
                onClick = viewModel::save,
                modifier = Modifier.fillMaxWidth(),
                enabled = state.loaded,
            ) {
                Text(stringResource(R.string.speichern))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SteuerklasseDropdown(
    value: Int,
    onValueChange: (Int) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val options = (1..6).toList()
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
    ) {
        OutlinedTextField(
            value = "${romanNumeral(value)} ($value)",
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.steuerklasse)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text("${romanNumeral(option)} ($option)") },
                    onClick = {
                        onValueChange(option)
                        expanded = false
                    },
                )
            }
        }
    }
}

/**
 * Title + explanatory subtitle, the layout every profile section repeats.
 *
 * Extracted because the screen now has eight of them and the explanations carry
 * real legal weight (which figure belongs in which field); duplicating the
 * two-Text-plus-Spacer block eight times is how one of them silently loses its
 * hint.
 */
@Composable
private fun SectionHeader(titleRes: Int, hintRes: Int) {
    Text(
        text = stringResource(titleRes),
        style = MaterialTheme.typography.titleMedium,
    )
    Spacer(Modifier.height(4.dp))
    Text(
        text = stringResource(hintRes),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))
}

/**
 * Bundesland picker with an explicit "keine Angabe" entry.
 *
 * The null option is not decoration: without a Bundesland the app simply omits
 * Kirchensteuer from the estimate, which is the correct behaviour for the
 * majority who are not church-tax liable.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BundeslandDropdown(
    value: Bundesland?,
    onValueChange: (Bundesland?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val noneLabel = stringResource(R.string.bundesland_keine_angabe)
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
    ) {
        OutlinedTextField(
            value = value?.displayName ?: noneLabel,
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.bundesland_titel)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            DropdownMenuItem(
                text = { Text(noneLabel) },
                onClick = {
                    onValueChange(null)
                    expanded = false
                },
            )
            Bundesland.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.displayName) },
                    onClick = {
                        onValueChange(option)
                        expanded = false
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MaritalStatusDropdown(
    value: MaritalStatus,
    onValueChange: (MaritalStatus) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
    ) {
        OutlinedTextField(
            value = stringResource(maritalStatusLabel(value)),
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.familienstand)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            MaritalStatus.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(stringResource(maritalStatusLabel(option))) },
                    onClick = {
                        onValueChange(option)
                        expanded = false
                    },
                )
            }
        }
    }
}

private fun romanNumeral(n: Int): String = when (n) {
    1 -> "I"
    2 -> "II"
    3 -> "III"
    4 -> "IV"
    5 -> "V"
    6 -> "VI"
    else -> n.toString()
}

private fun taxpayerTypeLabel(type: TaxpayerType): Int = when (type) {
    TaxpayerType.EMPLOYEE -> R.string.typ_employee
    TaxpayerType.FREELANCER -> R.string.typ_freelancer
    TaxpayerType.SELF_EMPLOYED -> R.string.typ_self_employed
    TaxpayerType.PENSIONER -> R.string.typ_pensioner
}

private fun maritalStatusLabel(status: MaritalStatus): Int = when (status) {
    MaritalStatus.SINGLE -> R.string.familienstand_single
    MaritalStatus.MARRIED -> R.string.familienstand_married
    MaritalStatus.DIVORCED -> R.string.familienstand_divorced
    MaritalStatus.WIDOWED -> R.string.familienstand_widowed
}
