package de.hemati.steuerapp.viewmodel

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import de.hemati.steuerapp.ServiceLocator
import de.hemati.steuerapp.data.db.TaxReturnDraftDao
import de.hemati.steuerapp.data.db.TaxReturnDraftEntity
import de.hemati.steuerapp.data.repo.ReceiptRepository
import de.hemati.steuerapp.data.repo.TaxProfileRepository
import de.hemati.steuerapp.pdf.TaxReturnPdfGenerator
import de.hemati.steuerapp.tax.RulesEngine
import de.hemati.steuerapp.tax.TaxReturnSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Serialisable snapshot of a [TaxReturnSummary], persisted as
 * [TaxReturnDraftEntity.totalsJson]. Kept independent of the tax-layer classes
 * (which are not `@Serializable`) so the DB snapshot format stays stable.
 */
@Serializable
data class CategoryTotalSnapshot(
    val category: String,
    val receiptCount: Int,
    val rawSumCents: Long,
    val deductibleCents: Long,
    val paragraph: String?,
    val ratePercent: Int?,
    val capCents: Long?,
    val anlage: String?,
    val anlageHint: String?,
    val note: String,
)

@Serializable
data class TaxReturnSnapshot(
    val taxYear: Int,
    val worthItemizing: Boolean,
    /** Reduces taxable income. Not addable to [totalTaxCreditCents]. */
    val totalIncomeDeductionCents: Long,
    /** §35a Steuerermäßigung — reduces the tax owed directly. */
    val totalTaxCreditCents: Long,
    val ruleYearUsed: Int,
    val ruleYearIsExact: Boolean,
    val taxCreditsAssumeFullInvoiceIsLabour: Boolean,
    /** Entfernungspauschale included in the Werbungskosten comparison. */
    val commuteAllowanceCents: Long,
    val commuteMayHitPublicTransportCap: Boolean,
    val categories: List<CategoryTotalSnapshot>,
)

/** UI state for the "Steuererklärung erstellen" screen. */
sealed interface TaxReturnUiState {
    data object Idle : TaxReturnUiState
    data object Loading : TaxReturnUiState
    data class Done(val pdf: File, val summary: TaxReturnSummary) : TaxReturnUiState
    /**
     * PDF generation failed. Deliberately carries no message: the underlying
     * exceptions are English, so the UI shows a fixed German sentence and the
     * technical detail goes to Logcat instead of to the user.
     */
    data object Error : TaxReturnUiState
}

/**
 * Backs [de.hemati.steuerapp.ui.screens.TaxReturnScreen].
 *
 * On [create]: loads the year's receipts + the tax profile, runs the pure
 * [RulesEngine.summarize], renders the PDF via [TaxReturnPdfGenerator], persists
 * a [TaxReturnDraftEntity] (pdf path + serialised totals) and exposes the file +
 * summary for the screen to display and share.
 */
class TaxReturnViewModel(
    private val appContext: Context,
    private val receiptRepository: ReceiptRepository,
    private val taxProfileRepository: TaxProfileRepository,
    private val draftDao: TaxReturnDraftDao,
    private val pdfGenerator: TaxReturnPdfGenerator,
) : ViewModel() {

    private val _uiState = MutableStateFlow<TaxReturnUiState>(TaxReturnUiState.Idle)
    val uiState: StateFlow<TaxReturnUiState> = _uiState.asStateFlow()

    private val json = Json { prettyPrint = true; encodeDefaults = true }

    fun create(taxYear: Int) {
        _uiState.value = TaxReturnUiState.Loading
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val receipts = receiptRepository.allReceipts.first()
                    val profile = taxProfileRepository.get()
                    val summary = RulesEngine.summarize(receipts, profile, taxYear)
                    val pdf = pdfGenerator.generate(appContext, summary, receipts, profile)
                    val snapshot = summary.toSnapshot()
                    draftDao.insert(
                        TaxReturnDraftEntity(
                            taxYear = taxYear,
                            pdfPath = pdf.absolutePath,
                            totalsJson = json.encodeToString(snapshot),
                        ),
                    )
                    pdf to summary
                }
                _uiState.value = TaxReturnUiState.Done(result.first, result.second)
            } catch (e: Exception) {
                // The exception text is English (JDK/PdfDocument); log it, show German.
                Log.e(TAG, "Tax return PDF generation failed", e)
                _uiState.value = TaxReturnUiState.Error
            }
        }
    }

    /** Resets to [TaxReturnUiState.Idle] (e.g. when the user changes the year). */
    fun reset() {
        _uiState.value = TaxReturnUiState.Idle
    }

    private fun TaxReturnSummary.toSnapshot(): TaxReturnSnapshot = TaxReturnSnapshot(
        taxYear = taxYear,
        worthItemizing = worthItemizing,
        totalIncomeDeductionCents = totalIncomeDeductionCents,
        totalTaxCreditCents = totalTaxCreditCents,
        ruleYearUsed = ruleYearUsed,
        ruleYearIsExact = ruleYearIsExact,
        taxCreditsAssumeFullInvoiceIsLabour = taxCreditsAssumeFullInvoiceIsLabour,
        commuteAllowanceCents = commuteAllowanceCents,
        commuteMayHitPublicTransportCap = commuteMayHitPublicTransportCap,
        categories = perCategory.values.map { t ->
            CategoryTotalSnapshot(
                category = t.category.name,
                receiptCount = t.receiptCount,
                rawSumCents = t.rawSumCents,
                deductibleCents = t.deductibleCents,
                paragraph = t.appliedRule?.paragraph,
                ratePercent = t.appliedRule?.ratePercent,
                capCents = t.appliedRule?.capCents,
                anlage = t.anlage?.anlageName,
                anlageHint = t.anlage?.hint,
                note = t.note,
            )
        },
    )

    companion object {
        private const val TAG = "TaxReturnViewModel"
        /** ViewModel factory wired from [ServiceLocator] (no DI framework). */
        fun factory(): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return TaxReturnViewModel(
                    appContext = ServiceLocator.applicationContext,
                    receiptRepository = ServiceLocator.receiptRepository,
                    taxProfileRepository = ServiceLocator.taxProfileRepository,
                    draftDao = ServiceLocator.database.taxReturnDraftDao(),
                    pdfGenerator = TaxReturnPdfGenerator(),
                ) as T
            }
        }
    }
}
