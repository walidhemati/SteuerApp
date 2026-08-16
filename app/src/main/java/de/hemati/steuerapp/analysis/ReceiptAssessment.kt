package de.hemati.steuerapp.analysis

import de.hemati.steuerapp.api.ReceiptVerdict
import de.hemati.steuerapp.data.model.DeductionCategory
import de.hemati.steuerapp.data.model.VerdictSource
import de.hemati.steuerapp.ocr.ParsedReceipt
import de.hemati.steuerapp.tax.LocalVerdict
import java.time.LocalDate

/**
 * One receipt's finished assessment, whatever engine produced it.
 *
 * This is the engine-neutral type everything downstream of
 * [ReceiptClassificationCoordinator] consumes, so nothing outside `api/` ever touches the
 * Claude wire type [ReceiptVerdict] again. [category] is the ENUM rather than a string,
 * which confines [DeductionCategory.fromClaudeString] to [fromClaude] — the one place a
 * free-form model answer enters the app.
 *
 * Build ONLY through the companion factories: they are the single place where the
 * 0.0..1.0 confidence clamp and the parser-fallback merge happen. Constructing this class
 * by hand somewhere else is how one of those two invariants gets quietly skipped.
 *
 * @property matchedKeywords German feature labels behind a local verdict; always empty for
 *   an AI verdict, which explains itself through [reason] instead.
 */
data class ReceiptAssessment(
    val vendor: String,
    val dateIso: String,
    val grossAmountCents: Long,
    val vatAmountCents: Long?,
    val category: DeductionCategory,
    val deductible: Boolean,
    val confidence: Double,
    val citedParagraph: String?,
    val reason: String,
    val source: VerdictSource,
    val matchedKeywords: List<String>,
) {
    companion object {

        /** Shown when neither the parser nor the model could name the merchant. */
        internal const val UNKNOWN_VENDOR = "Unbekannt"

        /**
         * Merges a [LocalVerdict] with the parser's field extraction. Cannot fail: the
         * local classifier always yields a verdict and every parser field has a fallback,
         * which is what makes an offline capture a complete, savable receipt.
         */
        fun fromLocal(local: LocalVerdict, parsed: ParsedReceipt): ReceiptAssessment =
            ReceiptAssessment(
                vendor = parsed.vendor?.takeIf { it.isNotBlank() } ?: UNKNOWN_VENDOR,
                dateIso = parsed.dateIso ?: LocalDate.now().toString(),
                grossAmountCents = parsed.grossCents ?: 0L,
                vatAmountCents = parsed.vatCents,
                category = local.category,
                deductible = local.deductible,
                confidence = local.confidence.coerceIn(0.0, 1.0),
                citedParagraph = local.citedParagraph,
                reason = local.reason,
                source = VerdictSource.LOCAL,
                matchedKeywords = local.matchedKeywords,
            )

        /**
         * Adopts a Claude verdict, with parser values filling anything the model left
         * blank or implausible. A model that returns `grossAmountCents = 0` has told us
         * nothing, so the parser's figure is preferred over storing a zero-euro receipt.
         */
        fun fromClaude(verdict: ReceiptVerdict, parsed: ParsedReceipt): ReceiptAssessment =
            ReceiptAssessment(
                vendor = verdict.vendor.ifBlank {
                    parsed.vendor?.takeIf { it.isNotBlank() } ?: UNKNOWN_VENDOR
                },
                dateIso = verdict.date.ifBlank { parsed.dateIso ?: LocalDate.now().toString() },
                grossAmountCents =
                    if (verdict.grossAmountCents > 0L) verdict.grossAmountCents
                    else parsed.grossCents ?: 0L,
                vatAmountCents = verdict.vatAmountCents ?: parsed.vatCents,
                category = DeductionCategory.fromClaudeString(verdict.category),
                deductible = verdict.deductible,
                confidence = verdict.confidence.coerceIn(0.0, 1.0),
                citedParagraph = verdict.citedParagraph.ifBlank { null },
                reason = verdict.reason,
                source = VerdictSource.AI,
                // Keyword evidence is a property of the rules engine; the model argues in
                // prose. Faking labels here would make the "Erkannte Merkmale" row lie.
                matchedKeywords = emptyList(),
            )
    }
}
