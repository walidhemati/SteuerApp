package de.hemati.steuerapp.tax

/**
 * Result of applying the §33 Abs. 3 EStG zumutbare Belastung to one year's
 * außergewöhnliche Belastungen (medical and care costs).
 *
 * All amounts are integer cents.
 *
 * @property thresholdCents the zumutbare Belastung itself — the share of the
 *   expenses the taxpayer has to bear out of their own income before §33 gives
 *   anything back.
 * @property deductibleCents the part above the threshold. Its unit is a
 *   reduction of *taxable income*, so it is worth this figure times the marginal
 *   rate and must never be added to a §35a Steuerermäßigung (see `TaxEffect` in
 *   the data layer and the two separate totals in [TaxReturnSummary]).
 * @property notDeductibleCents the part swallowed by the threshold. Together
 *   with [deductibleCents] it always adds back up to the expenses that were
 *   passed in, so the UI can show a complete, gap-free split.
 * @property bracket the household bracket actually used. Echoed back because a
 *   caller may have resolved it elsewhere, and the figures are only auditable
 *   next to the bracket that produced them.
 * @property explanation ready-to-display German sentence naming the § and the
 *   arithmetic. German and built in Kotlin because the tax package must stay
 *   free of Android imports and therefore cannot reach `strings.xml` — the same
 *   documented exception [LocalClassifier]'s reason strings live under.
 */
data class ZumutbareBelastungResult(
    val thresholdCents: Long,
    val deductibleCents: Long,
    val notDeductibleCents: Long,
    val bracket: HouseholdBracket,
    val explanation: String,
)

/**
 * The §33 Abs. 3 EStG zumutbare Belastung: the threshold above which
 * außergewöhnliche Belastungen actually reduce the taxable income.
 *
 * The one thing this object exists to get right is that the statutory
 * percentages apply **stepwise**. Each rate touches only the slice of the
 * Gesamtbetrag der Einkünfte that falls inside its own step; the top rate is
 * never applied to the whole income. That is the reading of BFH VI R 75/14 of
 * 19.01.2017, which overturned the previous administrative practice. For a
 * household with two children and 60.000 € the stepwise threshold is 1.735,30 €
 * while the old flat reading yields 2.400 € — the difference is 664,70 € of
 * deduction that a sick user would silently never see. Every numeric anchor
 * comes from [TaxYearConstants]; nothing is re-declared here.
 *
 * The caller owns the income figure, and it must be the Gesamtbetrag der
 * Einkünfte — see [thresholdCents], where getting that wrong is the one error
 * here that overstates a refund. Where no income is recorded there is no
 * conservative substitute either: a guessed threshold understates a sick user's
 * deduction while omitting the threshold overstates it, so a caller must state
 * which of the two it did instead of quietly picking one.
 */
object ZumutbareBelastung {

    /** Basis-point denominator: 10.000 bp = 100 %. */
    private const val BASIS_POINT_SCALE = 10_000L

    /**
     * Resolves the [HouseholdBracket] from household facts rather than trusting
     * a bracket handed in by a caller — the bracket is a derived value, and a
     * caller that derives it wrongly moves the threshold by hundreds of euros.
     *
     * "Children" means children for whom the taxpayer is entitled to a
     * Freibetrag under §32 Abs. 6 EStG or to Kindergeld, per the statute — not
     * simply children living in the household. A negative [numberOfChildren] is
     * coerced to 0, because a stored profile can hold nonsense and a negative
     * count must not fall through into a child bracket by accident.
     *
     * Note that [jointAssessment] only matters when there are no children: the
     * statute's child columns make no distinction between Einzel- and
     * Zusammenveranlagung, so splitting changes nothing once a child is counted.
     *
     * [jointAssessment] means "the income tax is computed under §32a Abs. 5 or
     * 6" — Zusammenveranlagung, but also the Witwen-/Gnadensplitting of the year
     * after a spouse's death — not simply "married". A caller that maps only the
     * MARRIED status errs in the safe direction (the single column is the higher
     * threshold and thus the smaller deduction), which is why this function takes
     * the resolved flag rather than a marital status it would have to interpret.
     */
    fun bracketFor(jointAssessment: Boolean, numberOfChildren: Int): HouseholdBracket {
        val children = numberOfChildren.coerceAtLeast(0)
        return when {
            children >= 3 -> HouseholdBracket.THREE_OR_MORE_CHILDREN
            children >= 1 -> HouseholdBracket.ONE_OR_TWO_CHILDREN
            jointAssessment -> HouseholdBracket.JOINT_NO_CHILDREN
            else -> HouseholdBracket.SINGLE_NO_CHILDREN
        }
    }

    /**
     * The zumutbare Belastung in cents for a Gesamtbetrag der Einkünfte of
     * [totalIncomeCents] in [taxYear], computed stepwise per BFH VI R 75/14.
     *
     * A negative income (a loss year) yields 0: there is no income to bear the
     * burden out of, so the whole expense deducts.
     *
     * @param totalIncomeCents the Gesamtbetrag der Einkünfte (§2 Abs. 3 EStG) —
     *   NOT the zu versteuerndes Einkommen. The zvE is the smaller figure: it is
     *   the GdE after Sonderausgaben, after these very außergewöhnliche
     *   Belastungen and after the Freibeträge. Passing a zvE therefore computes
     *   too LOW a threshold and reports too MUCH deduction, which is the one
     *   direction this app must not err in. `TaxProfileEntity` stores a zvE (for
     *   the §32a tariff), so the two are not interchangeable at the call site.
     * @throws IllegalStateException if the constant table carries no rates for
     *   [bracket], which can only happen if that table was edited wrongly.
     */
    fun thresholdCents(
        totalIncomeCents: Long,
        taxYear: Int,
        bracket: HouseholdBracket,
    ): Long {
        val table = TaxYearConstants.forYear(taxYear).zumutbareBelastung
        // The table is a compile-time constant covering all four brackets, and
        // `ZumutbareBelastungTest` pins that. A missing entry can therefore only
        // mean the table was edited wrongly, and failing loudly in the test run
        // beats substituting some other bracket's rates — that would put a wrong
        // Euro figure into the PDF the user hands to the Finanzamt.
        val rates = table.ratesBasisPoints[bracket]
            ?: error("ZumutbareBelastungTable has no rates for $bracket")

        val income = totalIncomeCents.coerceAtLeast(0L)
        val boundariesCents = table.stepBoundariesEuro.map { it * 100L }

        var threshold = 0L
        var lowerCents = 0L
        for (index in rates.indices) {
            // The last rate has no boundary above it — it applies to everything
            // beyond the final step, which is why there is one rate more than
            // there are boundaries.
            val upperCents = boundariesCents.getOrNull(index)
            val cappedIncome = if (upperCents == null) income else minOf(income, upperCents)
            val portion = cappedIncome - lowerCents
            if (portion <= 0L) break
            // Integer division floors, and it floors per step, so the total
            // lands BELOW its exact value by under a cent per step — under three
            // cents in all, the table having three steps. That direction favours
            // the TAXPAYER, not the Finanzamt: a lower threshold is a larger
            // deduction. Rounding up instead would quietly cost the user money on
            // every §33 claim, and three cents of overstatement cannot turn a
            // hopeless claim into a plausible one — the Finanzamt recomputes the
            // figure to the cent anyway.
            //
            // Written as quotient + remainder rather than `portion * rate / SCALE`
            // because that product overflows Long above ~1,3e16 cents of income,
            // and an overflowed threshold comes out NEGATIVE — which would report
            // more deduction than there were expenses at all. The two forms are
            // exactly equal for any non-negative portion and any rate up to
            // 10.000 bp, so no figure changes.
            threshold += portion / BASIS_POINT_SCALE * rates[index] +
                portion % BASIS_POINT_SCALE * rates[index] / BASIS_POINT_SCALE
            if (upperCents == null) break
            lowerCents = upperCents
        }
        return threshold
    }

    /**
     * Splits [expensesCents] of außergewöhnliche Belastungen into the part the
     * taxpayer must bear and the part that deducts, and renders the German
     * explanation.
     *
     * A negative [expensesCents] is coerced to 0 rather than turned into a
     * negative deduction. [totalIncomeCents] carries the same contract as in
     * [thresholdCents] — it is the Gesamtbetrag der Einkünfte, not the zvE.
     */
    fun apply(
        expensesCents: Long,
        totalIncomeCents: Long,
        taxYear: Int,
        bracket: HouseholdBracket,
    ): ZumutbareBelastungResult {
        val expenses = expensesCents.coerceAtLeast(0L)
        val threshold = thresholdCents(totalIncomeCents, taxYear, bracket)
        val deductible = (expenses - threshold).coerceAtLeast(0L)
        // Taken as a minimum rather than as `expenses - deductible` so the split
        // is exhaustive by construction: below the threshold the difference
        // would go negative.
        val notDeductible = minOf(expenses, threshold)
        // The § is read off the table instead of being spelled out here, so the
        // sentence cannot drift away from the figures it cites.
        val paragraph = TaxYearConstants.forYear(taxYear).zumutbareBelastung.paragraph

        val explanation = buildString {
            append("Zumutbare Belastung ")
            append(formatEuro(threshold))
            append(" (")
            append(paragraph)
            append(", gestaffelt) — ")
            if (deductible > 0L) {
                append("von ")
                append(formatEuro(expenses))
                append(" außergewöhnlichen Belastungen sind ")
                append(formatEuro(deductible))
                append(" abziehbar.")
            } else {
                // Covers "below" and "exactly equal" with one wording, so the
                // sentence never claims a difference that is zero.
                append("die außergewöhnlichen Belastungen von ")
                append(formatEuro(expenses))
                append(" übersteigen die zumutbare Belastung nicht, es ist nichts abziehbar.")
            }
        }

        return ZumutbareBelastungResult(
            thresholdCents = threshold,
            deductibleCents = deductible,
            notDeductibleCents = notDeductible,
            bracket = bracket,
            explanation = explanation,
        )
    }

    /**
     * Formats non-negative integer cents German-style, e.g. 173_530 →
     * "1.735,30 €".
     *
     * Assembled by hand rather than with `NumberFormat` or a locale-sensitive
     * `String.format`: the tax package must emit the same German text on a
     * device set to any locale, and it may not import `android.*` to ask for
     * one. It duplicates the helper private to [RulesEngine] instead of sharing
     * it, because that one puts the symbol first ("€1.735,30") while the §33
     * sentence reads with the symbol last — and [RulesEngine] is owned
     * elsewhere.
     */
    private fun formatEuro(cents: Long): String {
        val euros = cents / 100
        val remainder = (cents % 100).toInt()
        val grouped = euros.toString()
            .reversed()
            .chunked(3)
            .joinToString(".")
            .reversed()
        val remainderText = if (remainder < 10) "0$remainder" else "$remainder"
        return "$grouped,$remainderText €"
    }
}
