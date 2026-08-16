package de.hemati.steuerapp.viewmodel

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import de.hemati.steuerapp.R
import de.hemati.steuerapp.ServiceLocator
import de.hemati.steuerapp.analysis.AnalysisOutcome
import de.hemati.steuerapp.analysis.ReceiptAssessment
import de.hemati.steuerapp.analysis.ReceiptClassificationCoordinator
import de.hemati.steuerapp.data.db.ReceiptEntity
import de.hemati.steuerapp.data.repo.ReceiptRepository
import de.hemati.steuerapp.data.repo.TaxProfileRepository
import de.hemati.steuerapp.ocr.OcrService
import de.hemati.steuerapp.ocr.ReceiptTextParser
import de.hemati.steuerapp.security.ImageCrypto
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * UI state for the capture flow, modelled as a state machine that mirrors the
 * pipeline stages: preview → processing → result / error.
 */
sealed interface CaptureUiState {
    /** Camera live preview; waiting for the shutter. */
    data object Preview : CaptureUiState

    /**
     * A pipeline stage is running. [stepRes] is a `@StringRes` rather than a literal so
     * the spinner label finally comes from strings.xml like every other user-facing text.
     */
    data class Processing(@StringRes val stepRes: Int) : CaptureUiState

    /**
     * Analysis finished. ALWAYS reachable — classification has no failure mode since the
     * local rules engine runs offline on every capture.
     *
     * [draft] is the [ReceiptEntity] proposed for saving; [outcome] carries the verdict's
     * provenance, its matched keywords and whatever the optional AI step did, so the card
     * can show a non-blocking notice instead of a dead end.
     */
    data class Result(val draft: ReceiptEntity, val outcome: AnalysisOutcome) : CaptureUiState

    /**
     * ONLY encryption/OCR failures reach here now; classification never does.
     *
     * Carries a string RESOURCE, not a message: the underlying exceptions come from
     * ML Kit, OkHttp and the JDK, whose `message` text is English. Interpolating it
     * put half-English sentences in front of a German-only user, so the technical
     * detail goes to Logcat and the user gets an actionable German sentence.
     */
    data class Error(@StringRes val messageRes: Int) : CaptureUiState

    /** Receipt persisted; [id] is the new row id for navigation. */
    data class Saved(val id: Long) : CaptureUiState
}

/**
 * Drives the capture pipeline and also exposes list/detail helpers reused by the
 * list and detail screens.
 *
 * Pipeline (see [onImageCaptured]):
 *  1. JPEG-compress the in-memory bitmap and [ImageCrypto.encryptToFile] it into
 *     filesDir/receipts/{uuid}.enc — the plaintext image is NEVER written to disk.
 *  2. On-device OCR ([OcrService.recognize]).
 *  3. Heuristic prefill ([ReceiptTextParser.parse]).
 *  4. Classification through [ReceiptClassificationCoordinator]: the offline rules
 *     engine always, Claude only if the user opted in AND stored a key. Needs neither
 *     a tax profile, nor a key, nor a network — it cannot fail.
 *  5. Build a [ReceiptEntity] from the assessment and expose it for confirmation.
 *     [save] persists it.
 *
 * Because step 4 always yields a verdict, the encrypted image is deleted only when
 * steps 1–2 fail or the user discards the draft — never because of a classification
 * outcome.
 */
class ReceiptViewModel(
    private val imageCrypto: ImageCrypto,
    private val ocrService: OcrService,
    private val coordinator: ReceiptClassificationCoordinator,
    private val receiptRepository: ReceiptRepository,
    private val taxProfileRepository: TaxProfileRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow<CaptureUiState>(CaptureUiState.Preview)
    val uiState: StateFlow<CaptureUiState> = _uiState.asStateFlow()

    /** Encrypted file for the receipt currently awaiting confirmation, if any. */
    private var pendingEncryptedFile: File? = null

    /** Stream of all stored receipts, used by the list screen (next step). */
    val allReceipts: Flow<List<ReceiptEntity>> = receiptRepository.allReceipts

    // ---- capture pipeline -------------------------------------------------

    fun onImageCaptured(bitmap: Bitmap) {
        viewModelScope.launch {
            // Abandon any prior unsaved capture before starting a new one.
            discardPendingFile()

            val encryptedFile: File
            try {
                _uiState.value = CaptureUiState.Processing(R.string.schritt_verschluesseln)
                encryptedFile = withContext(Dispatchers.IO) {
                    val jpeg = compressToJpeg(bitmap)
                    val dest = File(imageCrypto.receiptsDir(), "${UUID.randomUUID()}.enc")
                    // Only the ciphertext ever touches disk; jpeg stays in memory.
                    imageCrypto.encryptToFile(jpeg, dest)
                    dest
                }
            } catch (e: Exception) {
                Log.e(TAG, "Receipt image encryption failed", e)
                _uiState.value = CaptureUiState.Error(R.string.fehler_bild_speichern)
                return@launch
            }

            val ocrText: String
            try {
                _uiState.value = CaptureUiState.Processing(R.string.schritt_ocr)
                ocrText = ocrService.recognize(bitmap)
            } catch (e: Exception) {
                encryptedFile.delete()
                Log.e(TAG, "ML Kit text recognition failed", e)
                _uiState.value = CaptureUiState.Error(R.string.fehler_texterkennung)
                return@launch
            }

            val parsed = ReceiptTextParser.parse(ocrText)

            // No profile gate: a missing tax profile lowers the local confidence and is
            // reported via AnalysisOutcome.profileMissing, it does not stop the capture.
            val profile = taxProfileRepository.get()
            // The year of the RECEIPT, not of the scan — a December receipt photographed
            // in January must stay in the year it belongs to.
            val taxYear = ReceiptClassificationCoordinator.taxYearFor(parsed)

            _uiState.value = CaptureUiState.Processing(R.string.schritt_lokale_einstufung)
            val outcome = coordinator.classify(ocrText, parsed, profile, taxYear)

            val draft = buildEntity(
                assessment = outcome.assessment,
                ocrText = ocrText,
                encryptedPath = encryptedFile.absolutePath,
                taxYear = taxYear,
                // Taken from the parser rather than from the assessment: the labour
                // share is a transcription of what the invoice states, not part of
                // the deductibility verdict, and the parser only reports it when the
                // invoice is unambiguous about it.
                labourCostCents = parsed.labourCostCents,
            )
            pendingEncryptedFile = encryptedFile
            _uiState.value = CaptureUiState.Result(draft, outcome)
        }
    }

    /** Persists the confirmed draft and transitions to [CaptureUiState.Saved]. */
    fun save() {
        val current = _uiState.value
        if (current !is CaptureUiState.Result) return
        viewModelScope.launch {
            val id = receiptRepository.insert(current.draft)
            // File now belongs to a saved receipt; do not delete it on reset.
            pendingEncryptedFile = null
            _uiState.value = CaptureUiState.Saved(id)
        }
    }

    /** Discards the current result/error and returns to the live preview. */
    fun discard() {
        viewModelScope.launch { discardPendingFile() }
        _uiState.value = CaptureUiState.Preview
    }

    /** Resets to preview without deleting a just-saved file (used after navigation). */
    fun resetToPreview() {
        pendingEncryptedFile = null
        _uiState.value = CaptureUiState.Preview
    }

    // ---- list / detail helpers (used by later screens) --------------------

    suspend fun getById(id: Long): ReceiptEntity? = receiptRepository.getById(id)

    /**
     * Decrypts the receipt image off the main thread via
     * [ImageCrypto.decryptFromFile] and decodes it into a [Bitmap]. The
     * plaintext exists ONLY in the returned in-memory bitmap; it is never written
     * back to disk. Returns null if the file is missing or cannot be decoded.
     */
    suspend fun decryptImage(receipt: ReceiptEntity): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = imageCrypto.decryptFromFile(File(receipt.imagePathEncrypted))
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()
    }

    /**
     * Persists an edited [notes] value for [receipt] (blank is stored as null).
     *
     * `copy` deliberately carries [ReceiptEntity.verdictSource] over unchanged: a note is
     * an annotation, not a verdict override, so a row must not start claiming
     * [de.hemati.steuerapp.data.model.VerdictSource.MANUAL] just because the user typed
     * something. Only a future control that edits the category or the deductible flag may
     * set that.
     */
    fun updateNotes(receipt: ReceiptEntity, notes: String) {
        viewModelScope.launch {
            receiptRepository.update(receipt.copy(notes = notes.ifBlank { null }))
        }
    }

    /**
     * Persists an edited §35a Arbeitskosten figure for [receipt].
     *
     * Clamped into 0..gross: a labour share above the invoice total is a typo, and
     * left unclamped it would inflate the §35a credit without bound. Blank clears
     * the value back to null, which restores the honest "computed from the gross,
     * treat as an upper bound" warning rather than leaving a stale number behind.
     *
     * Like [updateNotes] this deliberately does not touch
     * [ReceiptEntity.verdictSource]: transcribing a figure off the invoice is not
     * overriding the verdict about what the receipt is.
     */
    fun updateLabourCost(receipt: ReceiptEntity, labourCostCents: Long?) {
        viewModelScope.launch {
            receiptRepository.update(
                receipt.copy(
                    labourCostCents = labourCostCents
                        ?.coerceIn(0L, receipt.grossAmountCents),
                ),
            )
        }
    }

    fun delete(receipt: ReceiptEntity) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { File(receipt.imagePathEncrypted).delete() }
            receiptRepository.delete(receipt)
        }
    }

    // ---- internals --------------------------------------------------------

    private suspend fun discardPendingFile() {
        pendingEncryptedFile?.let { file ->
            withContext(Dispatchers.IO) { file.delete() }
        }
        pendingEncryptedFile = null
    }

    private fun compressToJpeg(bitmap: Bitmap): ByteArray {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        return out.toByteArray()
    }

    /**
     * Straight field-for-field mapping: the parser-fallback merge and the 0.0..1.0
     * confidence clamp both already happened in [ReceiptAssessment]'s factories, so there
     * is exactly one place where either can be got wrong.
     *
     * [ReceiptAssessment.source] is stamped onto every written row, which is why no
     * stored receipt can end up with an unknown or guessed provenance.
     */
    private fun buildEntity(
        assessment: ReceiptAssessment,
        ocrText: String,
        encryptedPath: String,
        taxYear: Int,
        labourCostCents: Long?,
    ): ReceiptEntity = ReceiptEntity(
        imagePathEncrypted = encryptedPath,
        date = assessment.dateIso,
        vendor = assessment.vendor,
        grossAmountCents = assessment.grossAmountCents,
        vatAmountCents = assessment.vatAmountCents,
        category = assessment.category,
        deductible = assessment.deductible,
        confidence = assessment.confidence.toFloat(),
        citedParagraph = assessment.citedParagraph,
        reason = assessment.reason.ifBlank { null },
        taxYear = taxYear,
        notes = null,
        ocrText = ocrText,
        verdictSource = assessment.source,
        labourCostCents = labourCostCents,
    )

    companion object {
        private const val TAG = "ReceiptViewModel"
        private const val JPEG_QUALITY = 85

        /** ViewModel factory wired from [ServiceLocator] (no DI framework). */
        fun factory(): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return ReceiptViewModel(
                    imageCrypto = ServiceLocator.imageCrypto,
                    ocrService = ServiceLocator.ocrService,
                    coordinator = ServiceLocator.classificationCoordinator,
                    receiptRepository = ServiceLocator.receiptRepository,
                    taxProfileRepository = ServiceLocator.taxProfileRepository,
                ) as T
            }
        }
    }
}
