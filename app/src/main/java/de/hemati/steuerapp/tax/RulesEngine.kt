package de.hemati.steuerapp.tax

import de.hemati.steuerapp.data.db.MaritalStatus
import de.hemati.steuerapp.data.db.ReceiptEntity
import de.hemati.steuerapp.data.db.TaxProfileEntity
import de.hemati.steuerapp.data.model.DeductionCategory
import de.hemati.steuerapp.data.model.TaxEffect

/**
 * Aggregated result for one deduction category within a tax-return summary.
 *
 * All amounts are in integer cents. [rawSumCents] is the plain sum of eligible
 * receipts in the category; [deductibleCents] is the amount that actually
 * reduces the tax burden after applying the governing rule (e.g. §35a 20 % +
 * cap, or the Arbeitnehmer-Pauschbetrag floor). [appliedRule] is the rule whose
 * cap/rate produced [deductibleCents], if any.
 *
 * [effect] states the *unit* of [deductibleCents]: a reduction of taxable income
 * or a direct reduction of the tax owed. Never sum [deductibleCents] across
 * categories with different effects.
 */
data class CategoryTotal(
    val category: DeductionCategory,
    val receiptCount: Int,
    val rawSumCents: Long,
    val deductibleCents: Long,
    val effect: TaxEffect,
    val appliedRule: TaxRule?,
    val anlage: AnlageTarget?,
    val note: String,
)

/**
 * Full summary produced by [RulesEngine.summarize] for a single tax year.
 *
 * The two totals are deliberately separate and must never be added together:
 * they are different units. See [TaxEffect].
 *
 * @property worthItemizing true when the itemised Werbungskosten exceed the
 *   Arbeitnehmer-Pauschbetrag, i.e. listing individual receipts beats the
 *   automatic lump sum.
 * @property totalIncomeDeductionCents sum of the categories that reduce *taxable
 *   income* (Werbungskosten, Sonderausgaben, §33). The actual tax saved is this
 *   figure times the marginal rate, which this app does not compute.
 * @property totalTaxCreditCents sum of the §35a Steuerermäßigungen, which reduce
 *   the *tax owed* one-for-one.
 * @property ruleYearUsed the year whose rule table was actually applied.
 * @property ruleYearIsExact false when [ruleYearUsed] differs from [taxYear],
 *   i.e. the figures come from a fallback year and must be treated as indicative.
 * @property taxCreditsAssumeFullInvoiceIsLabour true when at least one §35a
 *   category was computed from gross receipt totals. §35a only covers
 *   Arbeitskosten, so those credits are an UPPER BOUND, not a filing figure.
 * @property commuteAllowanceCents the Entfernungspauschale computed from the
 *   profile's commute data, included in the Werbungskosten comparison. Zero when
 *   the profile has no commute data.
 * @property commuteMayHitPublicTransportCap true when [commuteAllowanceCents]
 *   exceeds the €4.500 Höchstbetrag that applies to commuters NOT using their own
 *   or a company car (§9 Abs. 1 Nr. 4 EStG). The app does not know the mode of
 *   transport, so the figure is left uncapped and the caller must warn.
 * @property itemisedWerbungskostenCents the figure that was actually weighed against
 *   the Arbeitnehmer-Pauschbetrag: receipts PLUS the commute and home-office
 *   allowances, plus union dues in years where they are not additional. Exposed
 *   because [worthItemizing] is a verdict about this number, and a caller that
 *   prints the receipts-only sum next to that verdict produces a self-contradiction
 *   ("0,00 € exceeds the 1.230 € Pauschbetrag") — the PDF did exactly that until
 *   this field existed.
 * @property homeOfficeAllowanceCents the §4 Abs. 5 Satz 1 Nr. 6c Tagespauschale
 *   derived from the profile's home-office days, already capped at the annual
 *   ceiling. Part of the Werbungskosten comparison, like the commute.
 * @property unionDuesCents Gewerkschafts-/Berufsverbandsbeiträge from the profile.
 * @property unionDuesAdditionalToPauschbetrag true from 2026 on, when the dues are
 *   deductible ON TOP of the Arbeitnehmer-Pauschbetrag and are therefore kept OUT
 *   of the comparison against it and added afterwards.
 * @property additionalIncomeDeductionCents the part of the income deductions that
 *   the Finanzamt would NOT grant anyway — i.e. the itemised Werbungskosten minus
 *   the Arbeitnehmer-Pauschbetrag, plus the other income deductions. This, not
 *   [totalIncomeDeductionCents], is what a euro saving may be computed from:
 *   the Pauschbetrag is granted automatically and buys the user nothing extra.
 * @property zumutbareBelastung the §33 Abs. 3 threshold applied to the
 *   außergewöhnliche Belastungen, or null when the profile lacks the income
 *   needed to compute it (in which case that category is passed through
 *   unreduced and the caller must say so).
 * @property burdenWithoutDeductions the tax burden on the profile's stated income
 *   before the additional deductions, or null when no income is recorded. Carries
 *   the marginal and average rates the UI shows.
 * @property estimatedIncomeTaxSavingCents euros of tax actually saved by
 *   [additionalIncomeDeductionCents], run through the §32a tariff plus Soli and
 *   Kirchensteuer. Null when no income is recorded.
 * @property estimatedTotalSavingCents [estimatedIncomeTaxSavingCents] plus the
 *   USABLE part of [totalTaxCreditCents], i.e. minus [unusableTaxCreditCents].
 *   Adding those two IS legitimate — unlike the raw deduction sums, both are
 *   already euros of tax — and this field exists so the UI never has to do that
 *   addition itself and get the units wrong. Null when no income is recorded.
 * @property unusableTaxCreditCents the part of [totalTaxCreditCents] that cannot
 *   take effect because §35a only reduces the assessed income tax and never below
 *   zero: an unused Ermäßigung is neither refunded nor carried forward. 0 for
 *   every ordinary taxpayer, and equal to the whole credit for someone under the
 *   Grundfreibetrag. Null when no income is recorded, like the other estimates —
 *   without an income the app cannot know whether the credit fits.
 * @property gwgOverLimitCount number of Werbungskosten receipts whose net amount
 *   exceeds the §6 Abs. 2 EStG 800 € limit and which therefore probably have to be
 *   depreciated over their useful life rather than deducted in full.
 * @property labourCostReceiptCount §35a receipts for which a separately stated
 *   Arbeitskosten figure was available, so their credit is exact rather than an
 *   upper bound.
 * @property commuteAndHomeOfficeImplausible true when commuting days plus
 *   home-office days exceed a plausible working year; only one of the two is
 *   allowed per calendar day, so the caller must warn.
 */
data class TaxReturnSummary(
    val taxYear: Int,
    val perCategory: Map<DeductionCategory, CategoryTotal>,
    val appliedRules: List<TaxRule>,
    val worthItemizing: Boolean,
    val totalIncomeDeductionCents: Long,
    val totalTaxCreditCents: Long,
    val ruleYearUsed: Int,
    val ruleYearIsExact: Boolean,
    val taxCreditsAssumeFullInvoiceIsLabour: Boolean,
    val commuteAllowanceCents: Long,
    val commuteMayHitPublicTransportCap: Boolean,
    val itemisedWerbungskostenCents: Long = 0L,
    val homeOfficeAllowanceCents: Long = 0L,
    val unionDuesCents: Long = 0L,
    val unionDuesAdditionalToPauschbetrag: Boolean = false,
    val additionalIncomeDeductionCents: Long = 0L,
    val zumutbareBelastung: ZumutbareBelastungResult? = null,
    val burdenWithoutDeductions: TaxBurden? = null,
    val estimatedIncomeTaxSavingCents: Long? = null,
    val estimatedTotalSavingCents: Long? = null,
    val unusableTaxCreditCents: Long? = null,
    val gwgOverLimitCount: Int = 0,
    val labourCostReceiptCount: Int = 0,
    val commuteAndHomeOfficeImplausible: Boolean = false,
)

/**
 * Pure, side-effect-free engine that turns stored receipts + the tax profile
 * into a categorised return summary using the versioned [TaxRuleTable].
 */
object RulesEngine {

    /** §9 Abs. 1 Nr. 4 EStG Höchstbetrag for commuters without their own car. */
    const val PUBLIC_TRANSPORT_CAP_CENTS = 450000L // €4.500,00

    /**
     * Working days in a plausible five-day German year, holidays deducted.
     *
     * Used only to detect a contradiction: §4 Abs. 5 Satz 1 Nr. 6c EStG permits
     * either the Tagespauschale or the Entfernungspauschale for a given calendar
     * day, never both, so commute days plus home-office days materially above
     * this figure means at least one of the two counts the same days twice.
     */
    const val PLAUSIBLE_WORK_DAYS = 230

    /**
     * Id of the [TaxRuleTable] rule that makes Gewerkschafts-/Berufsverbands-
     * beiträge deductible ON TOP of the Arbeitnehmer-Pauschbetrag (from 2026).
     *
     * The additionality is keyed on that rule being present in the year's table
     * rather than on a year literal in this file, for the same reason the
     * Tagespauschale reads its rate off the rule: the table has to stay the single
     * place a future change is made, and a year whose table drops the rule must not
     * keep granting the extra deduction. Keying on the id also lets the rule be
     * added to [TaxReturnSummary.appliedRules], so the UI and the PDF can cite the
     * § behind the extra amount instead of printing an uncited figure.
     *
     * A renamed id therefore makes the app forget the rule — a miss — and never
     * invent one, which is the safe direction for a figure that goes to the
     * Finanzamt.
     */
    const val UNION_DUES_ADDITIONAL_RULE_ID = "gewerkschaftsbeitraege_zusatz"

    /**
     * Entfernungspauschale for [taxYear] in cents, derived from the profile's
     * one-way distance and commuting days using the year's tiered per-km rates.
     *
     * §9 EStG counts the SIMPLE (one-way) distance and applies the rate per tier
     * of kilometres, e.g. for 2025: 30 ct for km 1–20 plus 38 ct from km 21.
     *
     * Returns 0 when the profile is null, the commute data is missing, or either
     * value is non-positive — the caller must not treat 0 as "verified zero".
     *
     * The result is intentionally NOT capped at [PUBLIC_TRANSPORT_CAP_CENTS]: the
     * cap only applies to commuters who do not use their own or a company car,
     * and the app does not record the mode of transport. Callers surface
     * [TaxReturnSummary.commuteMayHitPublicTransportCap] instead.
     */
    fun commuteAllowanceCents(profile: TaxProfileEntity?, taxYear: Int): Long {
        val km = profile?.commuteOneWayKm ?: return 0L
        val days = profile.commuteDaysPerYear ?: return 0L
        if (km <= 0 || days <= 0) return 0L

        val tiers = TaxRuleTable.rulesFor(taxYear)
            .firstOrNull { it.kmRates != null }
            ?.kmRates
            ?: return 0L

        val centsPerDay = tiers.sumOf { tier ->
            val upper = tier.toKm?.coerceAtMost(km) ?: km
            val kmInTier = (upper - tier.fromKm + 1).coerceAtLeast(0)
            kmInTier.toLong() * tier.centsPerKm
        }
        return centsPerDay * days
    }

    /**
     * Homeoffice-Tagespauschale for [taxYear] in cents: 6 € per qualifying day,
     * capped at the annual €1.260 ceiling (§4 Abs. 5 Satz 1 Nr. 6c i. V. m. §9
     * Abs. 5 EStG).
     *
     * Both figures come from the year's [TaxRule.perDayCents] / [TaxRule.capCents]
     * rather than from constants here, so the rule table stays the single place a
     * future change has to be made. Returns 0 when the profile records no days —
     * never a guessed default, because a day count is something only the user knows.
     */
    fun homeOfficeAllowanceCents(profile: TaxProfileEntity?, taxYear: Int): Long {
        val days = profile?.homeOfficeDaysPerYear ?: return 0L
        if (days <= 0) return 0L

        val rule = TaxRuleTable.rulesFor(taxYear)
            .firstOrNull { it.perDayCents != null }
            ?: return 0L
        val perDay = rule.perDayCents ?: return 0L

        val raw = days.toLong() * perDay
        return rule.capCents?.let { minOf(raw, it) } ?: raw
    }

    /**
     * True when the receipt states an Arbeitskosten figure this engine can
     * actually compute with: present, not negative, and not above the invoice
     * total.
     *
     * A figure outside 0..gross is a transcription error, not a labour share, so
     * such a receipt is counted as one WITHOUT a stated share — it raises
     * [TaxReturnSummary.taxCreditsAssumeFullInvoiceIsLabour] and stays out of
     * [TaxReturnSummary.labourCostReceiptCount]. Calling it "stated" would clamp
     * the number quietly (the credit comes out the same either way, see
     * [eligibleBaseCents]) and suppress the one red warning that tells the user to
     * look at that invoice again — a clamp must not double as a way of hiding the
     * data bug it papered over.
     *
     * Written as a range check rather than `coerceIn`, which THROWS on an empty
     * range: a stored gross below zero must not crash the summary.
     */
    private fun hasUsableLabourShare(receipt: ReceiptEntity): Boolean {
        val labour = receipt.labourCostCents ?: return false
        return labour in 0L..receipt.grossAmountCents
    }

    /**
     * The amount §35a's percentage applies to for one receipt: the separately
     * stated Arbeitskosten when the invoice gives them, otherwise the gross total.
     *
     * §35a Abs. 2 and 3 EStG subsidise labour only. Falling back to the gross is
     * an admitted overstatement, which is why the fallback also drives
     * [TaxReturnSummary.taxCreditsAssumeFullInvoiceIsLabour]; a labour figure
     * above the gross would be a transcription error and is clamped rather than
     * trusted, since it could otherwise inflate the credit without limit.
     *
     * The clamp is `coerceAtLeast` + `coerceAtMost` and not `coerceIn(0, gross)`:
     * `coerceIn` throws `IllegalArgumentException` on an empty range, so a stored
     * gross below zero — a credit note, a corrupted row — would take down the whole
     * summary. This engine has to stay a total function; the Flow that renders its
     * result has no error branch to fall into. The upper bound is likewise floored
     * at zero, so no path here can hand back a negative base and turn 20 % of it
     * into a negative Steuerermäßigung.
     */
    private fun eligibleBaseCents(receipt: ReceiptEntity): Long {
        val gross = receipt.grossAmountCents
        return (receipt.labourCostCents ?: gross)
            .coerceAtLeast(0L)
            .coerceAtMost(gross.coerceAtLeast(0L))
    }

    /**
     * Counts Werbungskosten receipts whose NET amount exceeds the §6 Abs. 2 EStG
     * 800 € limit for geringwertige Wirtschaftsgüter.
     *
     * Above that limit an asset is in principle written off over its useful life
     * (§7 EStG) instead of deducted in full in the year of purchase — so a €1.500
     * desk claimed at once is simply wrong, however honestly it was captured.
     *
     * The net is derived as gross minus recognised VAT. When the OCR found no VAT
     * the gross is used as-is, which can warn on a receipt that is actually under
     * the limit; an unnecessary "please check" is a far cheaper error than a
     * silently overstated deduction.
     *
     * §6 Abs. 2 is about *Wirtschaftsgüter*, and nothing stored on a receipt says
     * whether it bought an asset or a service, so a €2.000 Fortbildung or a large
     * travel invoice trips this count too. That is the same deliberate direction:
     * the user is asked about a figure that is fine, rather than left with one that
     * is not.
     */
    private fun countOverGwgLimit(items: List<ReceiptEntity>, taxYear: Int): Int {
        val limit = TaxYearConstants.forYear(taxYear).gwgNetLimitCents
        return items.count { (it.grossAmountCents - (it.vatAmountCents ?: 0L)) > limit }
    }

    /** True when the profile marks the user as jointly assessed with a spouse. */
    private fun isJointlyAssessed(profile: TaxProfileEntity?): Boolean =
        profile?.maritalStatus == MaritalStatus.MARRIED.name

    /**
     * Groups the deductible receipts of [taxYear] by category, sums them, and
     * applies the year's rules:
     *  - §35a categories are limited to [TaxRule.ratePercent] % of the eligible
     *    expense, capped at [TaxRule.capCents].
     *  - Werbungskosten are compared against the Arbeitnehmer-Pauschbetrag; the
     *    higher of (itemised sum, Pauschbetrag) is deductible and
     *    [TaxReturnSummary.worthItemizing] reflects which won.
     *
     * @param receipts all stored receipts (any year); filtered internally.
     * @param profile the user's tax profile (reserved for future rule
     *   personalisation, e.g. employee-only Pauschbetrag); may be null.
     */
    fun summarize(
        receipts: List<ReceiptEntity>,
        profile: TaxProfileEntity?,
        taxYear: Int,
    ): TaxReturnSummary {
        val rules = TaxRuleTable.rulesFor(taxYear)
        val ruleYearUsed = TaxRuleTable.effectiveYear(taxYear)
        val relevant = receipts.filter { it.taxYear == taxYear && it.deductible }
        val commuteCents = commuteAllowanceCents(profile, taxYear)
        val homeOfficeCents = homeOfficeAllowanceCents(profile, taxYear)
        val unionDues = profile?.unionDuesCents?.coerceAtLeast(0L) ?: 0L
        // From 2026 union dues deduct ON TOP of the Pauschbetrag, so they must be
        // held out of the comparison against it and added afterwards. Keyed on the
        // rule actually present in the applied year's table (see
        // [UNION_DUES_ADDITIONAL_RULE_ID]) rather than on a year literal: `rules`
        // already IS the fallback year's table, so a year without the rule cannot
        // quietly grant it, and the rule can be cited in appliedRules.
        val unionDuesRule = rules.firstOrNull { it.id == UNION_DUES_ADDITIONAL_RULE_ID }
        val unionDuesAdditional = unionDues > 0L && unionDuesRule != null
        var creditsFromGross = false
        var labourCostReceipts = 0
        var gwgOverLimit = 0
        var pauschbetragCents = 0L
        var zumutbar: ZumutbareBelastungResult? = null

        val grouped: Map<DeductionCategory, List<ReceiptEntity>> =
            relevant.groupBy { it.category }

        val perCategory = LinkedHashMap<DeductionCategory, CategoryTotal>()
        val applied = mutableListOf<TaxRule>()
        var worthItemizing = false
        var itemisedWerbungskosten = 0L

        // Ensure a stable, meaningful ordering of categories in the output.
        val orderedCategories = listOf(
            DeductionCategory.WERBUNGSKOSTEN,
            DeductionCategory.HANDWERKERLEISTUNGEN,
            DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN,
            DeductionCategory.SONDERAUSGABEN,
            DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN,
        )

        for (category in orderedCategories) {
            val items = grouped[category].orEmpty()
            val rawSum = items.sumOf { it.grossAmountCents }

            // Skip empty categories unless it is Werbungskosten, where the
            // Pauschbetrag applies even with zero receipts (for the comparison).
            if (items.isEmpty() && category != DeductionCategory.WERBUNGSKOSTEN) {
                continue
            }

            when (category) {
                DeductionCategory.WERBUNGSKOSTEN -> {
                    val pauschRule = rules.firstOrNull { it.isFlatAllowance }
                    val pauschbetrag = pauschRule?.capCents ?: 0L
                    pauschbetragCents = pauschbetrag
                    gwgOverLimit = countOverGwgLimit(items, taxYear)
                    // The Entfernungspauschale and the Homeoffice-Tagespauschale are
                    // Werbungskosten without a receipt, and for most employees the
                    // commute alone dominates the total — both must be in the
                    // Pauschbetrag comparison or the verdict is wrong. Union dues are
                    // the deliberate exception from 2026 (see unionDuesAdditional).
                    val itemisedTotal = rawSum + commuteCents + homeOfficeCents +
                        if (unionDuesAdditional) 0L else unionDues
                    val itemsWin = itemisedTotal > pauschbetrag
                    worthItemizing = itemsWin
                    itemisedWerbungskosten = itemisedTotal
                    val deductible = maxOf(itemisedTotal, pauschbetrag) +
                        if (unionDuesAdditional) unionDues else 0L
                    pauschRule?.let(applied::add)
                    rules.firstOrNull { it.kmRates != null }
                        ?.takeIf { commuteCents > 0L }
                        ?.let(applied::add)
                    rules.firstOrNull { it.perDayCents != null }
                        ?.takeIf { homeOfficeCents > 0L }
                        ?.let(applied::add)
                    // Only when the additional arithmetic actually ran: the rule is
                    // the citation for the amount added past the Pauschbetrag, and
                    // citing it in a year where the dues merely went into the
                    // comparison would name a rule that changed nothing.
                    if (unionDuesAdditional) unionDuesRule?.let(applied::add)
                    perCategory[category] = CategoryTotal(
                        category = category,
                        receiptCount = items.size,
                        rawSumCents = rawSum,
                        deductibleCents = deductible,
                        effect = category.effect,
                        appliedRule = pauschRule,
                        anlage = anlageFor(category),
                        note = buildString {
                            if (commuteCents > 0L) {
                                append("Enthält Entfernungspauschale ")
                                append(formatEuro(commuteCents))
                                append(" (")
                                append(profile?.commuteOneWayKm)
                                append(" km einfach × ")
                                append(profile?.commuteDaysPerYear)
                                append(" Tage). ")
                            } else {
                                append(
                                    "Ohne Entfernungspauschale — Pendelstrecke und " +
                                        "Arbeitstage sind im Steuerprofil nicht erfasst. ",
                                )
                            }
                            if (homeOfficeCents > 0L) {
                                append("Enthält Homeoffice-Pauschale ")
                                append(formatEuro(homeOfficeCents))
                                append(" (")
                                append(profile?.homeOfficeDaysPerYear)
                                append(" Tage × 6 €, höchstens 1.260 €). ")
                            }
                            if (unionDues > 0L) {
                                append("Enthält Gewerkschaftsbeitrag ")
                                append(formatEuro(unionDues))
                                if (unionDuesAdditional) {
                                    append(
                                        " — ab 2026 zusätzlich zum Pauschbetrag, " +
                                            "daher nicht im Vergleich mit ihm",
                                    )
                                }
                                append(". ")
                                // The engine cannot detect that the same dues were
                                // also photographed: such a receipt is ordinary
                                // WERBUNGSKOSTEN (§9 Abs. 1 EStG names Beiträge zu
                                // Berufsverbänden) and nothing stored on it tells it
                                // apart from an Arbeitsmittel, so it would be summed
                                // into rawSum AND added again from the profile. Saying
                                // so next to the figure is the only handling available
                                // without a per-receipt marker.
                                append(
                                    "Der Betrag stammt aus dem Steuerprofil — ist " +
                                        "derselbe Beitrag zusätzlich als Beleg " +
                                        "erfasst, wird er doppelt gezählt. ",
                                )
                            }
                            append(
                                if (itemsWin) {
                                    "Einzelnachweis der Werbungskosten übersteigt den " +
                                        "Arbeitnehmer-Pauschbetrag — Einzelaufstellung " +
                                        "lohnt sich."
                                } else {
                                    "Werbungskosten liegen unter dem " +
                                        "Arbeitnehmer-Pauschbetrag; der Pauschbetrag " +
                                        "wird automatisch gewährt."
                                },
                            )
                        },
                    )
                }

                DeductionCategory.HANDWERKERLEISTUNGEN,
                DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN -> {
                    val rule = rules.firstOrNull { it.category == category }
                    val rate = rule?.ratePercent
                    val cap = rule?.capCents

                    // §35a covers Arbeitskosten only. Where the invoice states them
                    // separately that figure is the base; where it does not, the
                    // gross stands in and the result is an upper bound. Mixing the
                    // two within one category is normal, so the base is summed per
                    // receipt rather than from the category's gross total.
                    val eligibleBase = items.sumOf(::eligibleBaseCents)
                    // Counted with [hasUsableLabourShare], not `!= null`: a stored
                    // figure outside 0..gross was clamped to the gross and the credit
                    // therefore IS the gross-based upper bound, so the receipt has to
                    // carry the upper-bound warning like any other.
                    val withLabour = items.count(::hasUsableLabourShare)
                    labourCostReceipts += withLabour
                    if (withLabour < items.size) creditsFromGross = true

                    // Integer division floors, which is the conservative direction
                    // (never overstates the credit).
                    val reduced = if (rate != null) eligibleBase * rate / 100 else eligibleBase
                    val deductible = if (cap != null) minOf(reduced, cap) else reduced
                    val capped = cap != null && reduced > cap
                    rule?.let(applied::add)

                    perCategory[category] = CategoryTotal(
                        category = category,
                        receiptCount = items.size,
                        rawSumCents = rawSum,
                        deductibleCents = deductible,
                        effect = category.effect,
                        appliedRule = rule,
                        anlage = anlageFor(category),
                        note = buildString {
                            if (rate != null) {
                                append("Steuerermäßigung ")
                                append(rate)
                                append(" % der begünstigten Arbeitskosten")
                            }
                            if (capped) append(" (Höchstbetrag erreicht)")
                            if (withLabour == items.size && items.isNotEmpty()) {
                                append(
                                    ". Gerechnet auf die getrennt ausgewiesenen " +
                                        "Arbeitskosten (",
                                )
                                append(formatEuro(eligibleBase))
                                append(")")
                            } else {
                                append(
                                    ". OBERGRENZE: gerechnet auf den Rechnungsbetrag — " +
                                        "nur Arbeitskosten sind begünstigt, Material ist " +
                                        "auszunehmen",
                                )
                                if (withLabour > 0) {
                                    append(" (bei ")
                                    append(withLabour)
                                    append(" von ")
                                    append(items.size)
                                    append(" Belegen sind Arbeitskosten erfasst)")
                                }
                            }
                            append(".")
                            if (category == DeductionCategory.HANDWERKERLEISTUNGEN) {
                                append(" Unbare Zahlung erforderlich.")
                            }
                        }.trim().ifEmpty { "Aufwendungen erfasst." },
                    )
                }

                DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN -> {
                    val rule = rules.firstOrNull { it.category == category }
                    rule?.let(applied::add)

                    // §33 Abs. 3 EStG: these expenses deduct only ABOVE the zumutbare
                    // Belastung, which depends on income, splitting and children. With
                    // the income recorded the threshold is applied for real; without it
                    // the sum is passed through unreduced and the caller must say so,
                    // because silently subtracting a guessed threshold would understate
                    // a sick user's deduction and silently omitting it overstates it.
                    // The threshold's statutory base is the Gesamtbetrag der
                    // Einkünfte, and the profile stores a zu versteuerndes Einkommen
                    // (it has to: that is what §32a needs). The zvE is the SMALLER
                    // figure — it is the GdE after Sonderausgaben, after these very
                    // expenses and after the Freibeträge — so the threshold below is a
                    // LOWER bound and the deductible amount an UPPER one. Adding an
                    // estimated difference back would be an invented number, and
                    // dropping the threshold entirely overstates far more, so the
                    // figure is computed and the note says which way it can be wrong.
                    val income = profile?.annualTaxableIncomeCents
                    val result = income?.let {
                        ZumutbareBelastung.apply(
                            expensesCents = rawSum,
                            totalIncomeCents = it,
                            taxYear = taxYear,
                            bracket = ZumutbareBelastung.bracketFor(
                                jointAssessment = isJointlyAssessed(profile),
                                numberOfChildren = profile.numberOfChildren,
                            ),
                        )
                    }
                    zumutbar = result

                    perCategory[category] = CategoryTotal(
                        category = category,
                        receiptCount = items.size,
                        rawSumCents = rawSum,
                        deductibleCents = result?.deductibleCents ?: rawSum,
                        effect = category.effect,
                        appliedRule = rule,
                        anlage = anlageFor(category),
                        note = result?.let {
                            it.explanation +
                                " Grundlage der Grenze ist das im Steuerprofil " +
                                "erfasste zu versteuernde Einkommen; maßgeblich ist " +
                                "der Gesamtbetrag der Einkünfte, der höher liegt — " +
                                "die Grenze ist daher eher zu niedrig und der " +
                                "abziehbare Betrag eher zu hoch."
                        } ?: ("Ungekürzt summiert: die zumutbare Belastung " +
                            "(§33 Abs. 3 EStG) lässt sich ohne Angabe des " +
                            "Einkommens im Steuerprofil nicht berechnen. " +
                            "Abziehbar ist nur der Teil oberhalb dieser Grenze."),
                    )
                }

                else -> {
                    // SONDERAUSGABEN: informational, no reliable numeric cap encoded —
                    // pass the raw sum through and flag that individual limits must be
                    // checked. Vorsorgeaufwendungen dominate this category in practice
                    // and are not receipt-shaped, so no cap here would be honest.
                    val rule = rules.firstOrNull { it.category == category }
                    rule?.let(applied::add)
                    perCategory[category] = CategoryTotal(
                        category = category,
                        receiptCount = items.size,
                        rawSumCents = rawSum,
                        deductibleCents = rawSum,
                        effect = category.effect,
                        appliedRule = rule,
                        anlage = anlageFor(category),
                        note = "Betrag informativ summiert; individuelle Höchstbeträge/" +
                            "Voraussetzungen (${rule?.paragraph ?: "EStG"}) gesondert prüfen.",
                    )
                }
            }
        }

        // Two separate totals: income deductions and tax credits are different
        // units and summing them would produce a meaningless, inflated figure.
        val totalIncomeDeduction = perCategory.values
            .filter { it.effect == TaxEffect.INCOME_DEDUCTION }
            .sumOf { it.deductibleCents }
        val totalTaxCredit = perCategory.values
            .filter { it.effect == TaxEffect.TAX_CREDIT }
            .sumOf { it.deductibleCents }

        // Only the part BEYOND the automatic Arbeitnehmer-Pauschbetrag is worth
        // anything: the Pauschbetrag is granted whether or not the user collects a
        // single receipt, so counting it as a saving would credit the app with money
        // the Finanzamt hands over regardless. Everything outside Werbungskosten has
        // no comparable automatic allowance modelled here (the €36 Sonderausgaben-
        // Pauschbetrag of §10c EStG is ignored as immaterial) and counts in full.
        val additionalIncomeDeduction = perCategory.values
            .filter { it.effect == TaxEffect.INCOME_DEDUCTION }
            .sumOf { total ->
                if (total.category == DeductionCategory.WERBUNGSKOSTEN) {
                    (total.deductibleCents - pauschbetragCents).coerceAtLeast(0L)
                } else {
                    total.deductibleCents
                }
            }

        // The euro estimate. Requires an income; without one the app says so rather
        // than inventing a marginal rate. Running the deduction through the tariff is
        // also what makes the two figures addable at all: totalTaxCredit is already
        // euros of tax, and estimatedIncomeTaxSaving now is too. The raw deduction
        // sums above remain separate and must still never be summed.
        val subject = profile?.annualTaxableIncomeCents?.takeIf { it > 0L }?.let { income ->
            TaxSubject(
                taxableIncomeCents = income,
                taxYear = taxYear,
                jointAssessment = isJointlyAssessed(profile),
                bundesland = Bundesland.fromName(profile.bundesland),
                churchTaxLiable = profile.churchTaxLiable,
            )
        }
        val burden = subject?.let(IncomeTaxCalculator::burden)
        val incomeTaxSaving = subject?.let {
            IncomeTaxCalculator.savingFromDeductionCents(it, additionalIncomeDeduction)
        }

        // §35a ermäßigt die tarifliche Einkommensteuer — and can never push it below
        // zero: an Ermäßigung that finds no tax to reduce is neither refunded nor
        // carried forward. So the credit is worth at most the tax assessed AFTER the
        // income deductions above, which is why the tariff is evaluated on the
        // reduced income here and not on the stated one. Without this, a user under
        // the Grundfreibetrag with one craftsman's invoice was told they get 20 % of
        // it back — money that does not exist, printed in the PDF they hand over.
        //
        // The knock-on relief on Soli and Kirchensteuer (their base is the assessed
        // tax, which the Ermäßigung also lowers) is deliberately NOT added: it makes
        // this figure a slight UNDERstatement, the only safe direction for a number
        // the app presents as "you get this back".
        val assessedIncomeTaxAfterDeduction = subject?.let {
            IncomeTaxCalculator.incomeTaxCents(
                taxableIncomeCents =
                    (it.taxableIncomeCents - additionalIncomeDeduction).coerceAtLeast(0L),
                taxYear = it.taxYear,
                jointAssessment = it.jointAssessment,
            )
        }
        val usableTaxCredit = assessedIncomeTaxAfterDeduction?.let { minOf(totalTaxCredit, it) }
        val unusableTaxCredit = usableTaxCredit?.let { totalTaxCredit - it }
        // totalTaxCredit itself stays UNCLAMPED: it is the Steuerermäßigung to enter
        // in the Anlage, and the Finanzamt applies the ceiling itself. Only the euro
        // estimate may narrow it, and it must say so — hence the sentence appended to
        // the §35a categories below rather than a silently smaller total.
        if (unusableTaxCredit != null && unusableTaxCredit > 0L) {
            for (category in perCategory.keys.toList()) {
                val total = perCategory.getValue(category)
                if (total.effect != TaxEffect.TAX_CREDIT) continue
                perCategory[category] = total.copy(
                    note = total.note + " Die §35a-Ermäßigung kann höchstens die " +
                        "festgesetzte Einkommensteuer mindern; beim erfassten " +
                        "Einkommen bleiben davon " + formatEuro(unusableTaxCredit) +
                        " ohne Wirkung — ein Überhang wird weder ausgezahlt noch " +
                        "vorgetragen.",
                )
            }
        }

        return TaxReturnSummary(
            taxYear = taxYear,
            perCategory = perCategory,
            appliedRules = applied.distinctBy { it.id },
            worthItemizing = worthItemizing,
            totalIncomeDeductionCents = totalIncomeDeduction,
            totalTaxCreditCents = totalTaxCredit,
            ruleYearUsed = ruleYearUsed,
            ruleYearIsExact = ruleYearUsed == taxYear,
            taxCreditsAssumeFullInvoiceIsLabour = creditsFromGross,
            commuteAllowanceCents = commuteCents,
            commuteMayHitPublicTransportCap = commuteCents > PUBLIC_TRANSPORT_CAP_CENTS,
            itemisedWerbungskostenCents = itemisedWerbungskosten,
            homeOfficeAllowanceCents = homeOfficeCents,
            unionDuesCents = unionDues,
            unionDuesAdditionalToPauschbetrag = unionDuesAdditional,
            additionalIncomeDeductionCents = additionalIncomeDeduction,
            zumutbareBelastung = zumutbar,
            burdenWithoutDeductions = burden,
            estimatedIncomeTaxSavingCents = incomeTaxSaving,
            // Both limbs are null exactly when there is no income, so the total is
            // null in the same case; it is never a 0 standing in for "unknown".
            estimatedTotalSavingCents =
                if (incomeTaxSaving == null || usableTaxCredit == null) null
                else incomeTaxSaving + usableTaxCredit,
            unusableTaxCreditCents = unusableTaxCredit,
            gwgOverLimitCount = gwgOverLimit,
            labourCostReceiptCount = labourCostReceipts,
            commuteAndHomeOfficeImplausible =
                (profile?.commuteDaysPerYear ?: 0) +
                    (profile?.homeOfficeDaysPerYear ?: 0) > PLAUSIBLE_WORK_DAYS,
        )
    }

    /**
     * Renders the year's rule table as a compact, § -cited text block for
     * embedding into the Claude prompt. Keeping this derived from the same
     * [TaxRuleTable] guarantees the local summary and the model see identical
     * legal anchors. Only verified rules are presented as authoritative; others
     * are marked as unverified so the model does not over-trust them.
     */
    fun rulesPromptSummary(taxYear: Int): String {
        val rules = TaxRuleTable.rulesFor(taxYear)
        return buildString {
            append("Geltende Regeln für das Steuerjahr ")
            append(taxYear)
            append(":\n")
            for (r in rules) {
                append("- [")
                append(r.category.displayName)
                append("] ")
                append(r.paragraph)
                append(": ")
                append(r.description)
                if (r.ratePercent != null) {
                    append(" (Satz ")
                    append(r.ratePercent)
                    append(" %")
                    if (r.capCents != null) {
                        append(", Höchstbetrag ")
                        append(formatEuro(r.capCents))
                    }
                    append(")")
                } else if (r.capCents != null) {
                    append(" (Betrag ")
                    append(formatEuro(r.capCents))
                    append(")")
                }
                if (!r.verified) {
                    append(" [UNVERIFIZIERT — nicht als gesicherte Zahl verwenden]")
                }
                append("\n")
            }
        }
    }

    /** Formats integer cents as a German-style Euro string, e.g. 123000 → "€1.230,00". */
    private fun formatEuro(cents: Long): String {
        val euros = cents / 100
        val rem = (cents % 100).toInt()
        val eurosStr = euros.toString()
            .reversed()
            .chunked(3)
            .joinToString(".")
            .reversed()
        return "€%s,%02d".format(eurosStr, rem)
    }
}
