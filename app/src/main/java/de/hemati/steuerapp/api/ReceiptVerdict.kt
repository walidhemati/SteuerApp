package de.hemati.steuerapp.api

import kotlinx.serialization.Serializable

/**
 * Structured verdict returned by Claude for a single receipt. The JSON shape is
 * enforced by [VerdictSchema] via output_config (json_schema), so every field
 * below is guaranteed present in a successful response.
 *
 * Monetary values are integer cents to avoid floating-point rounding.
 * [category] is one of the DeductionCategory wire names (enum constant names).
 */
@Serializable
data class ReceiptVerdict(
    val vendor: String,
    /** ISO-8601 date (yyyy-MM-dd) of the receipt, best-effort from OCR text. */
    val date: String,
    val grossAmountCents: Long,
    val vatAmountCents: Long? = null,
    val category: String,
    val deductible: Boolean,
    /** Model confidence in [0.0, 1.0]. */
    val confidence: Double,
    /** Governing paragraph, e.g. "§ 35a Abs. 3 EStG". */
    val citedParagraph: String,
    /** Short German rationale for the individualized decision. */
    val reason: String,
)
