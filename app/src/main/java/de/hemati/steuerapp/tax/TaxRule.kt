package de.hemati.steuerapp.tax

import de.hemati.steuerapp.data.model.DeductionCategory

/**
 * A single versioned German income-tax rule, keyed by [taxYear] and citing the
 * governing [paragraph] (§) so the local summary and the Claude prompt always
 * refer to the same legal basis.
 *
 * Monetary caps are stored as integer cents ([capCents]) to match the rest of
 * the data layer. [ratePercent] is the deduction rate where a rule grants a
 * percentage of the eligible expense (e.g. §35a → 20%).
 *
 * @property taxYear the assessment year this rule is valid for.
 * @property id stable machine identifier (never localised).
 * @property category the deduction bucket this rule feeds.
 * @property paragraph the cited legal paragraph, e.g. "§35a Abs. 2 EStG".
 * @property description human-readable German description.
 * @property capCents upper limit of the deduction in cents, or null if uncapped.
 * @property ratePercent deduction rate in percent, or null if not rate-based.
 * @property isFlatAllowance true if this is a lump-sum allowance (Pauschbetrag)
 *   granted regardless of actual receipts.
 * @property verified true only if the numeric anchors were checked against a
 *   primary source (EStG / BMF). false entries are informational and MUST be
 *   verified before being relied upon.
 * @property sourceNote provenance / caveat note for this rule.
 */
data class TaxRule(
    val taxYear: Int,
    val id: String,
    val category: DeductionCategory,
    val paragraph: String,
    val description: String,
    val capCents: Long?,
    val ratePercent: Int?,
    val isFlatAllowance: Boolean,
    val verified: Boolean,
    val sourceNote: String,
    /**
     * Distance-based rates (Entfernungspauschale), ordered by [KmRate.fromKm],
     * or null for rules that are not distance-based. Present as structured data
     * so the rate is never re-derived from prose; the engine does not yet compute
     * a commute total because the app has no commute-distance input.
     */
    val kmRates: List<KmRate>? = null,
    /**
     * Per-day amount in cents for allowances counted in days rather than in
     * receipts — currently only the Homeoffice-Tagespauschale. Structured for the
     * same reason as [kmRates]: the engine multiplies it by a day count, so it
     * must never be re-read out of [description] prose. [capCents] holds the
     * annual ceiling that goes with it.
     */
    val perDayCents: Long? = null,
)

/**
 * One tier of a distance-based allowance: [centsPerKm] applies to every
 * kilometre from [fromKm] through [toKm] inclusive ([toKm] null = unbounded).
 *
 * Example (2025): 30 ct for km 1–20, 38 ct from km 21 onwards.
 * Example (2026): 38 ct from km 1 onwards, single unbounded tier.
 */
data class KmRate(
    val fromKm: Int,
    val toKm: Int?,
    val centsPerKm: Int,
)
