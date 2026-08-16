package de.hemati.steuerapp.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import de.hemati.steuerapp.ServiceLocator
import de.hemati.steuerapp.data.db.MaritalStatus
import de.hemati.steuerapp.data.db.TaxProfileEntity
import de.hemati.steuerapp.data.db.TaxpayerType
import de.hemati.steuerapp.data.repo.TaxProfileRepository
import de.hemati.steuerapp.tax.Bundesland
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Editable form state for the single-row tax profile (screen 4).
 *
 * [steuerklasse] is the German tax class stored as 1..6. [saved] flips to true
 * after a successful upsert so the UI can show a confirmation and pop back.
 *
 * The commute fields are held as raw strings so a half-typed value ("" or "1")
 * never destroys what the user is typing; they are parsed on [save].
 */
data class TaxProfileUiState(
    val steuerklasse: Int = 1,
    val taxpayerType: TaxpayerType = TaxpayerType.EMPLOYEE,
    val maritalStatus: MaritalStatus = MaritalStatus.SINGLE,
    val commuteOneWayKm: String = "",
    val commuteDaysPerYear: String = "",
    val annualTaxableIncomeEuro: String = "",
    val bundesland: Bundesland? = null,
    val churchTaxLiable: Boolean = false,
    val numberOfChildren: String = "",
    val homeOfficeDaysPerYear: String = "",
    val unionDuesEuro: String = "",
    val loaded: Boolean = false,
    val saved: Boolean = false,
) {
    /** Parsed one-way km, or null when blank/invalid. */
    val kmOrNull: Int? get() = commuteOneWayKm.toIntOrNull()?.takeIf { it > 0 }

    /** Parsed commuting days, or null when blank/invalid. */
    val daysOrNull: Int? get() = commuteDaysPerYear.toIntOrNull()
        ?.takeIf { it > 0 && it <= TaxProfileEntity.MAX_COMMUTE_DAYS }

    /**
     * True when exactly one of the two commute fields is filled in — the
     * allowance cannot be computed from half the data, so the UI warns instead of
     * silently dropping it.
     */
    val commuteIncomplete: Boolean
        get() = (kmOrNull == null) != (daysOrNull == null)

    /**
     * Taxable income in cents, or null when blank.
     *
     * Entered in whole euros: a zvE is a whole-euro figure on the Steuerbescheid,
     * and §32a rounds down to euros anyway, so cents here would be discarded.
     */
    val incomeCentsOrNull: Long? get() = annualTaxableIncomeEuro.toLongOrNull()
        ?.takeIf { it > 0L }
        ?.times(100L)

    /** Parsed home-office days, or null when blank/implausible. */
    val homeOfficeDaysOrNull: Int? get() = homeOfficeDaysPerYear.toIntOrNull()
        ?.takeIf { it > 0 && it <= TaxProfileEntity.MAX_HOME_OFFICE_DAYS }

    /** Annual union dues in cents, or null when blank. Entered in whole euros. */
    val unionDuesCentsOrNull: Long? get() = unionDuesEuro.toLongOrNull()
        ?.takeIf { it > 0L }
        ?.times(100L)

    /** Children count, defaulting to 0 — the conservative §33 Abs. 3 value. */
    val childrenOrZero: Int get() = numberOfChildren.toIntOrNull()?.coerceAtLeast(0) ?: 0

    /**
     * True when the commuting days and the home-office days together exceed a
     * plausible working year.
     *
     * §4 Abs. 5 Satz 1 Nr. 6c EStG allows only ONE of the two for any given day,
     * so a sum well above the ~230 working days of a five-day week means at least
     * one of the figures counts days twice. The app warns rather than silently
     * capping, because it cannot know which of the two numbers is the wrong one.
     */
    val commuteHomeOfficeImplausible: Boolean
        get() = (daysOrNull ?: 0) + (homeOfficeDaysOrNull ?: 0) > PLAUSIBLE_WORK_DAYS

    companion object {
        /** Working days in a typical five-day German year, holidays deducted. */
        const val PLAUSIBLE_WORK_DAYS = 230
    }
}

/**
 * Backs [de.hemati.steuerapp.ui.screens.TaxProfileScreen].
 *
 * On construction it prefills the form from the existing profile (if any) and
 * exposes granular update functions plus a [save] that upserts the fixed-id
 * [TaxProfileEntity].
 */
class TaxProfileViewModel(
    private val repository: TaxProfileRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(TaxProfileUiState())
    val uiState: StateFlow<TaxProfileUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val existing = repository.get()
            _uiState.update { current ->
                if (existing == null) {
                    current.copy(loaded = true)
                } else {
                    current.copy(
                        steuerklasse = existing.steuerklasse.coerceIn(1, 6),
                        taxpayerType = parseType(existing.taxpayerType),
                        maritalStatus = parseMarital(existing.maritalStatus),
                        commuteOneWayKm = existing.commuteOneWayKm?.toString() ?: "",
                        commuteDaysPerYear = existing.commuteDaysPerYear?.toString() ?: "",
                        // Cents → whole euros: the form only ever accepts euros,
                        // so a stored value must be shown the same way.
                        annualTaxableIncomeEuro =
                            existing.annualTaxableIncomeCents?.let { (it / 100L).toString() } ?: "",
                        bundesland = Bundesland.fromName(existing.bundesland),
                        churchTaxLiable = existing.churchTaxLiable,
                        numberOfChildren = existing.numberOfChildren
                            .takeIf { it > 0 }?.toString() ?: "",
                        homeOfficeDaysPerYear = existing.homeOfficeDaysPerYear?.toString() ?: "",
                        unionDuesEuro =
                            existing.unionDuesCents?.let { (it / 100L).toString() } ?: "",
                        loaded = true,
                    )
                }
            }
        }
    }

    fun onSteuerklasseChange(value: Int) {
        _uiState.update { it.copy(steuerklasse = value.coerceIn(1, 6), saved = false) }
    }

    fun onTaxpayerTypeChange(value: TaxpayerType) {
        _uiState.update { it.copy(taxpayerType = value, saved = false) }
    }

    fun onMaritalStatusChange(value: MaritalStatus) {
        _uiState.update { it.copy(maritalStatus = value, saved = false) }
    }

    /** Accepts digits only, so the field cannot hold an unparseable value. */
    fun onCommuteKmChange(value: String) {
        _uiState.update {
            it.copy(commuteOneWayKm = value.filter(Char::isDigit).take(4), saved = false)
        }
    }

    /** Accepts digits only; the plausibility bound is enforced on save. */
    fun onCommuteDaysChange(value: String) {
        _uiState.update {
            it.copy(commuteDaysPerYear = value.filter(Char::isDigit).take(3), saved = false)
        }
    }

    /** Accepts digits only; the zvE is entered in whole euros. */
    fun onIncomeChange(value: String) {
        _uiState.update {
            it.copy(annualTaxableIncomeEuro = value.filter(Char::isDigit).take(9), saved = false)
        }
    }

    fun onBundeslandChange(value: Bundesland?) {
        _uiState.update { it.copy(bundesland = value, saved = false) }
    }

    fun onChurchTaxChange(value: Boolean) {
        _uiState.update { it.copy(churchTaxLiable = value, saved = false) }
    }

    fun onChildrenChange(value: String) {
        _uiState.update {
            it.copy(numberOfChildren = value.filter(Char::isDigit).take(2), saved = false)
        }
    }

    fun onHomeOfficeDaysChange(value: String) {
        _uiState.update {
            it.copy(homeOfficeDaysPerYear = value.filter(Char::isDigit).take(3), saved = false)
        }
    }

    /** Accepts digits only; the annual dues are entered in whole euros. */
    fun onUnionDuesChange(value: String) {
        _uiState.update {
            it.copy(unionDuesEuro = value.filter(Char::isDigit).take(6), saved = false)
        }
    }

    /** Upserts the profile as the fixed single row (id == [TaxProfileEntity.FIXED_ID]). */
    fun save() {
        val state = _uiState.value
        viewModelScope.launch {
            repository.save(
                TaxProfileEntity(
                    id = TaxProfileEntity.FIXED_ID,
                    steuerklasse = state.steuerklasse,
                    taxpayerType = state.taxpayerType.name,
                    maritalStatus = state.maritalStatus.name,
                    // Both or neither: a lone value cannot produce an allowance.
                    commuteOneWayKm = state.kmOrNull?.takeIf { state.daysOrNull != null },
                    commuteDaysPerYear = state.daysOrNull?.takeIf { state.kmOrNull != null },
                    annualTaxableIncomeCents = state.incomeCentsOrNull,
                    // Only meaningful together with the church-tax flag, but stored
                    // regardless so unticking the flag does not lose the selection.
                    bundesland = state.bundesland?.name,
                    churchTaxLiable = state.churchTaxLiable,
                    numberOfChildren = state.childrenOrZero,
                    homeOfficeDaysPerYear = state.homeOfficeDaysOrNull,
                    unionDuesCents = state.unionDuesCentsOrNull,
                ),
            )
            _uiState.update { it.copy(saved = true) }
        }
    }

    private fun parseType(raw: String): TaxpayerType =
        runCatching { TaxpayerType.valueOf(raw) }.getOrDefault(TaxpayerType.EMPLOYEE)

    private fun parseMarital(raw: String): MaritalStatus =
        runCatching { MaritalStatus.valueOf(raw) }.getOrDefault(MaritalStatus.SINGLE)

    companion object {
        /** ViewModel factory wired from [ServiceLocator] (no DI framework). */
        fun factory(): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return TaxProfileViewModel(ServiceLocator.taxProfileRepository) as T
            }
        }
    }
}
