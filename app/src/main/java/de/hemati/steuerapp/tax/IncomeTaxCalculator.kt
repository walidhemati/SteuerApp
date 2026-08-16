package de.hemati.steuerapp.tax

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/**
 * The tax actually owed on a taxable income, split into its three statutory
 * components.
 *
 * All amounts are integer cents. [incomeTaxCents] is always a whole multiple of
 * 100 because §32a Abs. 1 EStG rounds the assessed tax down to full euros; the
 * two annex taxes are percentages of it and therefore land on arbitrary cents.
 *
 * The three rate figures are *informational* — they are what the UI shows next
 * to a deduction ("bei 42 % Grenzsteuersatz bringt das …"), not something the
 * calculator itself computes with. They are integer basis points (1 bp =
 * 0,01 %) so no percentage is ever a floating-point number.
 *
 * @property incomeTaxCents Einkommensteuer per §32a EStG, including the
 *   Splittingverfahren when the subject is jointly assessed.
 * @property solidaritySurchargeCents Solidaritätszuschlag per §§3, 4 SolzG 1995,
 *   levied on [incomeTaxCents] and not on the income.
 * @property churchTaxCents Kirchensteuer, likewise levied on [incomeTaxCents].
 *   An UPPER BOUND — see [IncomeTaxCalculator.churchTaxCents] for the two
 *   deliberate omissions that make it one.
 * @property totalCents the three components added up, and the only sum of them
 *   that is meaningful: all three are euros of tax owed on the same zvE, unlike
 *   the two totals of [TaxReturnSummary], which are different units. It is what a
 *   deduction is measured against in [IncomeTaxCalculator.savingFromDeductionCents].
 * @property averageRateBasisPoints Durchschnittssteuersatz: [incomeTaxCents]
 *   divided by the zvE. Income tax ONLY, so that it is directly comparable to
 *   the published tariff tables (2026, 80.000 € zvE → 28,08 %). Use
 *   [totalRateBasisPoints] for the figure including the annex taxes.
 * @property totalRateBasisPoints [totalCents] divided by the zvE — the share of
 *   the taxable income that actually leaves the household.
 * @property marginalRateBasisPoints Grenzsteuersatz: the rate §32a charges on the
 *   last euro of the zvE, i.e. the slope of its tariff zone (4.200 bp in the
 *   Spitzensteuersatz zone). Income tax only, and NOT the difference between two
 *   assessments — see [IncomeTaxCalculator.burden] for why differencing reports
 *   the wrong rate at exactly the incomes where it matters.
 * @property taxYearUsed the year whose tariff was actually applied.
 * @property taxYearIsExact false when [taxYearUsed] differs from the requested
 *   year, i.e. the figures come from a fallback year. A tariff from the wrong
 *   year is off by hundreds of euros, not by rounding, so the caller must warn —
 *   the same explicit-never-silent contract [TaxRuleTable] uses.
 */
data class TaxBurden(
    val incomeTaxCents: Long,
    val solidaritySurchargeCents: Long,
    val churchTaxCents: Long,
    val totalCents: Long,
    val averageRateBasisPoints: Int,
    val totalRateBasisPoints: Int,
    val marginalRateBasisPoints: Int,
    val taxYearUsed: Int,
    val taxYearIsExact: Boolean,
)

/**
 * Everything the tariff needs to know about one taxpayer.
 *
 * @property taxableIncomeCents the zu versteuerndes Einkommen — already net of
 *   every Werbungskosten-, Sonderausgaben- and §33 deduction. This class sits
 *   *after* [RulesEngine]; it does not deduct anything itself.
 * @property taxYear the Veranlagungszeitraum whose tariff is to be applied. A year
 *   without curated constants resolves to the closest tabulated one, which
 *   [TaxBurden.taxYearIsExact] reports; a tariff from the wrong year is off by
 *   hundreds of euros, so the caller must warn instead of presenting the figures
 *   as this year's.
 * @property jointAssessment Zusammenveranlagung, which triggers the
 *   Splittingverfahren (§32a Abs. 5 EStG) and doubles the Soli-Freigrenze.
 * @property bundesland needed only for the Kirchensteuer rate (8 % vs 9 %); null
 *   when the user has not stated one, in which case no church tax is computed.
 * @property churchTaxLiable whether the taxpayer belongs to a
 *   kirchensteuererhebende Religionsgemeinschaft. Church membership is not
 *   inferable from anything else the app stores, so it must be asked.
 */
data class TaxSubject(
    val taxableIncomeCents: Long,
    val taxYear: Int,
    val jointAssessment: Boolean = false,
    val bundesland: Bundesland? = null,
    val churchTaxLiable: Boolean = false,
)

/**
 * Pure, side-effect-free evaluation of the German income-tax tariff and its two
 * annex taxes, from the per-year anchors in [TaxYearConstants].
 *
 * This is the module that gives the rest of the app a number a user can feel:
 * [RulesEngine] can only say "1.738 € Werbungskosten", which is not an answer to
 * "what do I get back". [savingFromDeductionCents] turns the deduction into the
 * euros it actually saves, by assessing the whole burden twice and subtracting —
 * the only correct way, because the tariff is progressive and every one of the
 * three taxes has its own kinks, Freigrenzen and rounding steps.
 *
 * Deliberately NOT modelled, because the app has no input for them and a
 * plausible-looking wrong number is worse than an obviously missing one:
 * Kinderfreibetrag/Kindergeld-Günstigerprüfung, Progressionsvorbehalt on
 * Lohnersatzleistungen, §34 (außerordentliche Einkünfte), §32d (Abgeltungsteuer
 * on capital income), and any already-withheld Lohnsteuer. The figures here are
 * therefore the tax *owed on the stated zvE*, not the expected refund.
 */
object IncomeTaxCalculator {

    /** Statutory scale for the tariff polynomial: cents are 1/100, bp are 1/10.000. */
    private const val CENTS_PER_EURO = 100L
    private const val BASIS_POINTS_PER_UNIT = 10_000L

    /**
     * 24 significant digits, far more than the ~10 the tariff needs. The printed
     * §32a coefficients only have to be exact at the euro level; anything past
     * that is thrown away by the mandatory downward rounding, so the context
     * exists to keep intermediate products from rounding at all rather than to
     * express a real precision. HALF_UP because that is the direction the
     * statute's own worked examples use.
     */
    private val TARIFF_MATH = MathContext(24, RoundingMode.HALF_UP)

    /** The §32a divisor that turns euros above the zone reference into `y`/`z`. */
    private val TEN_THOUSAND = BigDecimal("10000")

    /** The 2 of `2a·v`, the slope of a progression zone. */
    private val TWO = BigDecimal("2")

    /** [BASIS_POINTS_PER_UNIT] for the BigDecimal side of the arithmetic. */
    private val BASIS_POINTS_SCALE = BigDecimal.valueOf(BASIS_POINTS_PER_UNIT)

    /**
     * Einkommensteuer on [taxableIncomeCents] for [taxYear], in cents — always a
     * whole number of euros.
     *
     * §32a Abs. 1 EStG in full:
     *  1. `x` is the zvE rounded DOWN to full euros;
     *  2. the last zone whose `fromEuro` `x` reaches supplies the formula;
     *  3. the resulting amount is rounded DOWN to a full euro (Satz 6,
     *     "auf den nächsten vollen Euro-Betrag abzurunden").
     *
     * Both roundings go DOWN — the income to the euro below it, then the tax to
     * the euro below that — so both favour the taxpayer over the Finanzamt.
     * Nothing in §32a ever rounds up, and nothing in this class does either
     * except the two display rates, which are not money.
     *
     * Step 3 is not cosmetic and callers must not treat it as noise: it is why
     * one extra euro of income just above the Grundfreibetrag still produces a
     * tax of 0 (14 % of 1 € = 0,14 € → 0 €), and it is why the marginal rate in
     * this class is the slope of the tariff zone rather than a difference of two
     * assessed amounts.
     *
     * For [jointAssessment] this applies §32a Abs. 5: the tax is twice the tax
     * on half the joint income. Doubling the *tax on half the income* is exactly
     * what makes the joint Grundfreibetrag twice the single one and what makes
     * the splitting advantage appear at all — the progression is climbed once, at
     * half speed, by both partners together.
     */
    fun incomeTaxCents(
        taxableIncomeCents: Long,
        taxYear: Int,
        jointAssessment: Boolean,
    ): Long {
        if (taxableIncomeCents <= 0L) return 0L
        val tariff = TaxYearConstants.forYear(taxYear).tariff
        return if (jointAssessment) {
            // Halve first, assess (including the euro rounding of Abs. 1), then
            // double. Integer halving of cents discards at most half a cent,
            // which can never move the result across a full-euro boundary and so
            // never changes the assessed amount.
            2L * singleTaxCents(taxableIncomeCents / 2L, tariff)
        } else {
            singleTaxCents(taxableIncomeCents, tariff)
        }
    }

    /**
     * Solidaritätszuschlag on an already-assessed income tax, in cents.
     *
     * The base is the *festgesetzte Einkommensteuer* — passing an income here
     * instead of a tax is the classic way to overstate this by a factor of four.
     *
     * §3 Abs. 3 SolzG 1995 gives a Freigrenze (doubled for §32a Abs. 5 cases):
     * below it the surcharge is zero. Above it §4 Satz 2 caps the surcharge at
     * [SolidaritySurcharge.milderungBasisPoints] of the amount exceeding the
     * Freigrenze. The `min` of the two limbs *is* the Milderungszone: just above
     * the Freigrenze the 11,9 % limb binds and the surcharge is a few cents,
     * and only from `est = Freigrenze · 119/64` upward does the plain 5,5 % take
     * over — that quotient is where `0,055 · est = 0,119 · (est − F)`, i.e. the
     * end of the Milderungszone. Expressing it as a minimum rather than as three
     * hand-written cases makes the function continuous by construction.
     *
     * Both limbs are [basisPointsOf] the respective base, so both truncate in the
     * taxpayer's favour — the safe direction for a figure this app presents as a
     * burden.
     */
    fun solidaritySurchargeCents(
        incomeTaxCents: Long,
        taxYear: Int,
        jointAssessment: Boolean,
    ): Long {
        if (incomeTaxCents <= 0L) return 0L
        val soli = TaxYearConstants.forYear(taxYear).soli
        val freigrenze =
            if (jointAssessment) soli.freigrenzeJointCents else soli.freigrenzeSingleCents
        if (incomeTaxCents <= freigrenze) return 0L

        val fullRateLimb = basisPointsOf(incomeTaxCents, soli.rateBasisPoints)
        val milderungLimb =
            basisPointsOf(incomeTaxCents - freigrenze, soli.milderungBasisPoints)
        return minOf(fullRateLimb, milderungLimb)
    }

    /**
     * Kirchensteuer on an already-assessed income tax, in cents. Zero unless the
     * taxpayer is [churchTaxLiable] and a [bundesland] is known, because the rate
     * is Landesrecht (8 % in Bayern and Baden-Württemberg, 9 % elsewhere) and
     * guessing 9 % for an unknown state would invent a liability.
     *
     * Two simplifications, both of which make this figure a slight
     * OVERSTATEMENT of the real church-tax burden — never an understatement, so
     * the app cannot promise money that is not there:
     *  - **No Kappung bei hohen Einkommen.** Most Landeskirchen cap the church
     *    tax at 2,75–4 % of the zvE, but only on application in some states and
     *    at differing rates, so the cap can bite for high earners and is not
     *    modelled.
     *  - **No Sonderausgaben-Rückkopplung.** Kirchensteuer paid is itself fully
     *    deductible (§10 Abs. 1 Nr. 4 EStG), which lowers the zvE, the income
     *    tax, and thus the church tax itself. Resolving that loop needs the
     *    *payment* year, not the assessment year, so the app would have to know
     *    the previous year's figures.
     *
     * Like the Soli, this is [basisPointsOf] the assessed tax, so the fraction of
     * a cent goes to the taxpayer — the only safe direction for a burden this app
     * already knows it overstates.
     */
    fun churchTaxCents(
        incomeTaxCents: Long,
        bundesland: Bundesland?,
        churchTaxLiable: Boolean,
    ): Long {
        if (!churchTaxLiable || incomeTaxCents <= 0L) return 0L
        val rateBasisPoints = bundesland?.churchTaxBasisPoints ?: return 0L
        return basisPointsOf(incomeTaxCents, rateBasisPoints)
    }

    /**
     * `floor(amountCents · basisPoints / 10.000)`: a statutory percentage of a
     * money amount, in whole cents. Both annex taxes are one call of this.
     *
     * The fraction of a cent is truncated away, i.e. it goes to the taxpayer —
     * the same direction as §32a's two roundings.
     *
     * Written as whole and remainder multiples of the bp scale rather than as
     * `amountCents * basisPoints / 10_000` because that product silently wraps
     * once the amount passes [Long.MAX_VALUE] / basisPoints, and the amount
     * ultimately derives from an income the user types: a wrapped surcharge would
     * be rendered as a plausible — or negative — euro figure instead of an
     * obviously impossible one. For every non-negative amount the two forms are
     * bit-identical (`a = 10.000q + s` ⇒ `⌊a·r/10.000⌋ = q·r + ⌊s·r/10.000⌋`), and
     * this form cannot overflow for any [Long] amount at a statutory rate.
     */
    private fun basisPointsOf(amountCents: Long, basisPoints: Int): Long =
        amountCents / BASIS_POINTS_PER_UNIT * basisPoints +
            amountCents % BASIS_POINTS_PER_UNIT * basisPoints / BASIS_POINTS_PER_UNIT

    /**
     * The full burden on [subject] — income tax, Soli and Kirchensteuer, their
     * total, and the three rate figures.
     *
     * The two annex taxes are computed from the income tax returned by
     * [incomeTaxCents], never from the income, and never from each other.
     *
     * The marginal rate is the slope of the tariff zone, not a difference of two
     * assessments; [marginalRateBasisPoints] carries the full reasoning, and it is
     * not a detail — the difference between the two readings is up to ten
     * percentage points at ordinary incomes.
     */
    fun burden(subject: TaxSubject): TaxBurden {
        val constants = TaxYearConstants.forYear(subject.taxYear)
        // A negative zvE is a loss year, not a negative tax: §2 gives 0.
        val incomeCents = subject.taxableIncomeCents.coerceAtLeast(0L)

        val incomeTax = incomeTaxCents(incomeCents, subject.taxYear, subject.jointAssessment)
        val soli = solidaritySurchargeCents(
            incomeTaxCents = incomeTax,
            taxYear = subject.taxYear,
            jointAssessment = subject.jointAssessment,
        )
        val church = churchTaxCents(
            incomeTaxCents = incomeTax,
            bundesland = subject.bundesland,
            churchTaxLiable = subject.churchTaxLiable,
        )

        val total = incomeTax + soli + church
        return TaxBurden(
            incomeTaxCents = incomeTax,
            solidaritySurchargeCents = soli,
            churchTaxCents = church,
            totalCents = total,
            averageRateBasisPoints = rateBasisPoints(incomeTax, incomeCents),
            totalRateBasisPoints = rateBasisPoints(total, incomeCents),
            marginalRateBasisPoints = marginalRateBasisPoints(
                incomeCents = incomeCents,
                tariff = constants.tariff,
                jointAssessment = subject.jointAssessment,
            ),
            taxYearUsed = constants.taxYear,
            taxYearIsExact = constants.taxYear == subject.taxYear,
        )
    }

    /**
     * What [deductionCents] of additional income deduction is actually worth to
     * [subject], in cents of reduced total burden.
     *
     * This is the whole point of the module: it converts "1.738 €
     * Werbungskosten" into "X € zurück". It is computed as
     * `burden(zvE) − burden(zvE − Abzug)` rather than as
     * `Abzug × Grenzsteuersatz`, because the deduction can span a zone boundary,
     * can drop the taxpayer out of the Soli-Milderungszone, and drags the church
     * tax down with the income tax — a single multiplication gets all three
     * wrong, and gets them wrong in the optimistic direction.
     *
     * The reduced income is clamped at zero, so a deduction larger than the whole
     * income is worth exactly the whole burden and no more. The return value is
     * clamped at zero as well; since all three taxes are monotone in the income
     * this can never bind, and it is here so that a future non-monotone rule
     * (a Freibetrag that phases out, say) cannot make the app display a negative
     * refund.
     *
     * Returns 0 for a taxpayer below the Grundfreibetrag. That is the honest
     * answer and the one this app exists to give correctly: someone who pays no
     * income tax gets nothing back for a receipt, however deductible it is.
     *
     * Both assessments are floored to full euros (§32a Abs. 1 Satz 6), so the
     * saving inherits that quantisation and can land up to a euro either side of
     * `Abzug × Grenzsteuersatz`: the €1.230 Arbeitnehmer-Pauschbetrag in the 42 %
     * zone saves 517 € of income tax, not the 516,60 € the rate suggests. That is
     * a statutory outcome and not an overstatement — the Finanzamt floors both
     * assessments too — but it is the one place in this class where a rounding can
     * move a figure UP, which is why it is stated here rather than left to be
     * rediscovered as a bug.
     */
    fun savingFromDeductionCents(subject: TaxSubject, deductionCents: Long): Long {
        if (deductionCents <= 0L) return 0L
        val before = burden(subject).totalCents
        val reducedIncome =
            (subject.taxableIncomeCents - deductionCents).coerceAtLeast(0L)
        val after = burden(subject.copy(taxableIncomeCents = reducedIncome)).totalCents
        return (before - after).coerceAtLeast(0L)
    }

    /**
     * §32a Abs. 1 for a single taxpayer: floor the income to euros, evaluate the
     * zone polynomial, floor the result to euros, return cents.
     */
    private fun singleTaxCents(taxableIncomeCents: Long, tariff: IncomeTaxTariff): Long {
        if (taxableIncomeCents <= 0L) return 0L
        val xEuros = BigDecimal.valueOf(taxableIncomeCents / CENTS_PER_EURO)
        val amountEuros = tariffAmountEuros(xEuros, tariff)
        return amountEuros.setScale(0, RoundingMode.FLOOR).toLong() * CENTS_PER_EURO
    }

    /**
     * The one zone that applies to [xEuros]: the last whose lower bound the income
     * reaches.
     *
     * `lastOrNull` rather than `last` so that a malformed zone list degrades to
     * "no tax" instead of throwing inside a money calculation. The bound is
     * inclusive because [TariffZone.fromEuro] is the first euro OF the zone
     * (12.349 € in 2026, one euro above the Grundfreibetrag), matching the
     * statute's "von … bis" wording.
     */
    private fun zoneFor(xEuros: BigDecimal, tariff: IncomeTaxTariff): TariffZone? =
        tariff.zones.lastOrNull { xEuros >= BigDecimal.valueOf(it.fromEuro) }

    /** The statute's `y` resp. `z`: `(x − Zonenanfang) / 10.000`. */
    private fun zoneOffset(xEuros: BigDecimal, zone: ProgressiveZone): BigDecimal =
        (xEuros - BigDecimal.valueOf(zone.referenceEuro)).divide(TEN_THOUSAND, TARIFF_MATH)

    /**
     * The raw §32a Abs. 1 tariff value in euros for an already whole-euro [xEuros],
     * without the downward rounding of the result — [singleTaxCents] owes that.
     *
     * The parameter is a [BigDecimal] because the polynomial is BigDecimal
     * arithmetic throughout; it is never called with a fractional euro amount,
     * since §32a defines the tariff only on whole euros.
     */
    private fun tariffAmountEuros(xEuros: BigDecimal, tariff: IncomeTaxTariff): BigDecimal =
        when (val zone = zoneFor(xEuros, tariff)) {
            null, is ZeroZone -> BigDecimal.ZERO

            is ProgressiveZone -> {
                val v = zoneOffset(xEuros, zone)
                zone.quadratic.multiply(v, TARIFF_MATH)
                    .add(zone.linear)
                    .multiply(v, TARIFF_MATH)
                    .add(zone.offset)
            }

            is ProportionalZone ->
                zone.rate.multiply(xEuros, TARIFF_MATH).subtract(zone.subtrahend)
        }

    /**
     * Grenzsteuersatz in basis points: the rate §32a charges on the next euro of
     * income — the slope of the applicable zone, NOT the difference between two
     * assessments.
     *
     * Differencing is the reading a reader expects, and it is wrong twice over. On
     * the *assessed* amounts `tax(zvE + 1 €) − tax(zvE)` is 0 ct for most euros
     * and 100 ct for the few that cross a euro boundary, because Satz 6 floors the
     * result: it reports 0 bp or 10.000 bp and never the 4.200 bp the 42 % zone
     * charges. On the *unrounded* polynomial it is a chord instead of a tangent,
     * and a chord laid across a zone boundary swallows the few cents by which the
     * statute's printed coefficients fail to meet there and reports them as tax —
     * at a 2025 zvE of 68.480 € that yields 3.259 bp and at a 2026 zvE of
     * 69.878 € 4.870 bp, where the statute charges 42 % in both cases. The UI
     * prints this figure as the Grenzsteuersatz, so a fifth of the rate lost or a
     * sixth invented is a materially wrong answer, not a rounding artefact.
     *
     * No differencing is needed, because the statutory coefficients ARE basis
     * points: for `(a·v + b)·v + c` with `v = (x − r)/10.000` the derivative is
     * `(2a·v + b)/10.000` per euro of income, hence plainly `2a·v + b` in bp. That
     * is why §32a prints 1.400 and 2.397 as the `b` of the two progression zones —
     * they are the entry rates of those zones — and why the slope at the end of
     * one zone equals the next zone's `b`.
     *
     * Evaluated at the FLOORED euro amount, the only `x` §32a defines: a zvE of
     * 12.348,99 € is the last euro of the Nullzone, not an undefined point between
     * two zones. That also makes this the rate the last euro of income actually
     * bore, which is what a caller multiplying it by a deduction needs — zero
     * below the Grundfreibetrag, where a deduction really is worth nothing.
     */
    private fun marginalRateBasisPoints(
        incomeCents: Long,
        tariff: IncomeTaxTariff,
        jointAssessment: Boolean,
    ): Int {
        if (incomeCents <= 0L) return 0
        // §32a Abs. 5: d/dx [2 · tarif(x/2)] = tarif'(x/2), so the joint marginal
        // rate is the single rate at half the joint income — the whole reason
        // splitting helps. Halved in cents first, exactly as the assessment does.
        val assessedCents = if (jointAssessment) incomeCents / 2L else incomeCents
        val xEuros = BigDecimal.valueOf(assessedCents / CENTS_PER_EURO)

        val slopeBasisPoints = when (val zone = zoneFor(xEuros, tariff)) {
            null, is ZeroZone -> BigDecimal.ZERO
            is ProgressiveZone -> zone.quadratic
                .multiply(TWO, TARIFF_MATH)
                .multiply(zoneOffset(xEuros, zone), TARIFF_MATH)
                .add(zone.linear)
            is ProportionalZone -> zone.rate.multiply(BASIS_POINTS_SCALE, TARIFF_MATH)
        }
        // HALF_UP on a display figure only: the last euro of the 2026 progression
        // zone slopes at 4.199,975 bp, which is the statute's 42 % and must print
        // as 42,0 % rather than 41,9 %.
        return slopeBasisPoints.setScale(0, RoundingMode.HALF_UP).toInt()
    }

    /**
     * [part] as a share of [whole] in basis points, rounded to the nearest bp
     * (half up — a display figure, so the direction buys nobody anything), and 0
     * when [whole] is not positive: a zero income must yield a rate, not an
     * ArithmeticException.
     *
     * Long arithmetic rather than [BigDecimal]: `part · 10.000` passes
     * [Long.MAX_VALUE] only above 9,2 · 10^14 cents, i.e. some 9 · 10^12 € of tax,
     * and unlike [basisPointsOf] — which is guarded against wrapping because it
     * produces EUROS the app prints — this one produces a percentage shown beside
     * those euros. An input that could reach the bound is an income no zvE can
     * hold; the guard would be decoration, and the bound is stated instead.
     */
    private fun rateBasisPoints(part: Long, whole: Long): Int {
        if (whole <= 0L || part <= 0L) return 0
        return ((part * BASIS_POINTS_PER_UNIT + whole / 2L) / whole).toInt()
    }
}
