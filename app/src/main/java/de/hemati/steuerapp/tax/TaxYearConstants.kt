package de.hemati.steuerapp.tax

import java.math.BigDecimal

/**
 * Per-year numeric anchors of the German income-tax tariff and its annex taxes.
 *
 * This file is deliberately separate from [TaxRuleTable]: that table describes
 * *what a receipt may be deducted as*, this one describes *what the state does
 * with the resulting taxable income*. The split keeps the receipt classifier
 * free of tariff arithmetic and lets [IncomeTaxCalculator] be tested against
 * published tariff figures without constructing receipts.
 *
 * Every number here was checked against a primary source (the consolidated law
 * text on gesetze-im-internet.de, cross-checked for zone continuity — see
 * [IncomeTaxTariff]). Nothing goes into this file that the code does not
 * actually compute with: allowances the app has no input for (Sparerpauschbetrag,
 * Übungsleiter-/Ehrenamtspauschale, Kinderfreibetrag) are intentionally absent
 * rather than encoded as decoration, because an unused constant is a number
 * nobody re-verifies and eventually a wrong one somebody trusts.
 *
 * All monetary values are integer cents. Rates are basis points (1 bp = 0,01 %)
 * so that no percentage is ever stored as a floating-point number; the only
 * decimals in the file are the statutory tariff coefficients, which are
 * [BigDecimal] built from strings.
 */

/**
 * One zone of the piecewise §32a Abs. 1 EStG tariff.
 *
 * §32a operates on `x` = the taxable income (zu versteuerndes Einkommen)
 * rounded DOWN to full euros, so all zone boundaries are whole euros rather
 * than cents.
 */
sealed interface TariffZone {
    /** First euro of zvE (inclusive) for which this zone applies. */
    val fromEuro: Long
}

/** The Nullzone: up to and including the Grundfreibetrag the tax is zero. */
data class ZeroZone(override val fromEuro: Long) : TariffZone

/**
 * A progression zone of the form `(quadratic · v + linear) · v + offset`, where
 * `v` is one ten-thousandth of the part of the income exceeding [referenceEuro]
 * — the `y` and `z` of the statute.
 */
data class ProgressiveZone(
    override val fromEuro: Long,
    val referenceEuro: Long,
    val quadratic: BigDecimal,
    val linear: BigDecimal,
    val offset: BigDecimal,
) : TariffZone

/**
 * A proportional zone of the form `rate · x − subtrahend`: the 42 %
 * Spitzensteuersatz and the 45 % Reichensteuer zones.
 */
data class ProportionalZone(
    override val fromEuro: Long,
    val rate: BigDecimal,
    val subtrahend: BigDecimal,
) : TariffZone

/**
 * The §32a Abs. 1 EStG tariff for one assessment year.
 *
 * [zones] is ordered ascending by [TariffZone.fromEuro] and covers the whole
 * income range without gaps; [IncomeTaxCalculator] selects the last zone whose
 * lower bound the income reaches.
 *
 * The coefficients are not independent: the statute chooses them so the
 * piecewise function is continuous at every boundary (to within the rounding of
 * the printed constants). `IncomeTaxTariffContinuityTest` re-derives each
 * boundary from both adjoining zones and fails if they diverge by more than a
 * euro — which is what makes a typo in one of these digits detectable at all.
 */
data class IncomeTaxTariff(
    val taxYear: Int,
    val grundfreibetragCents: Long,
    val grundfreibetragJointCents: Long,
    val zones: List<TariffZone>,
    val topRateFromEuro: Long,
    val richTaxFromEuro: Long,
    val paragraph: String,
    val sourceNote: String,
)

/**
 * Solidaritätszuschlag parameters (SolzG 1995).
 *
 * Since 2021 the surcharge has a Nullzone: below [freigrenzeSingleCents] of
 * *assessed income tax* (not income!) no surcharge is due at all. Above it, a
 * Milderungszone phases the 5,5 % in gradually — the surcharge may not exceed
 * [milderungBasisPoints] of the amount by which the assessed tax exceeds the
 * Freigrenze (§4 Satz 2 SolzG). Only well above the zone does the plain 5,5 %
 * apply, which is why ~90 % of former payers now pay nothing.
 */
data class SolidaritySurcharge(
    val taxYear: Int,
    val rateBasisPoints: Int,
    val freigrenzeSingleCents: Long,
    val freigrenzeJointCents: Long,
    val milderungBasisPoints: Int,
    val paragraph: String,
    val sourceNote: String,
)

/**
 * The four household brackets of the §33 Abs. 3 EStG zumutbare Belastung table.
 *
 * "Children" are those for whom the taxpayer is entitled to a Freibetrag under
 * §32 Abs. 6 EStG or to Kindergeld — not simply children living in the house.
 */
enum class HouseholdBracket {
    /** Einzelveranlagung, no children. */
    SINGLE_NO_CHILDREN,

    /** Zusammenveranlagung (Splitting), no children. */
    JOINT_NO_CHILDREN,

    /** One or two children. */
    ONE_OR_TWO_CHILDREN,

    /** Three or more children. */
    THREE_OR_MORE_CHILDREN,
}

/**
 * The §33 Abs. 3 EStG table of the zumutbare Belastung — the share of income a
 * taxpayer must bear themselves before extraordinary expenses deduct at all.
 *
 * [stepBoundariesEuro] holds the two step boundaries (15.340 € and 51.130 €);
 * [ratesBasisPoints] gives, per bracket, the three percentages for the parts of
 * the income falling into each step.
 *
 * The percentages apply *stepwise* to the portions of the income — not the
 * single highest percentage to the whole income. That reading was established
 * by BFH VI R 75/14 (19.01.2017) against the previous administrative practice
 * and lowers the threshold for nearly everyone; computing it the old way would
 * silently understate a sick user's deduction, so [ZumutbareBelastung] must
 * keep the stepwise form.
 */
data class ZumutbareBelastungTable(
    val stepBoundariesEuro: List<Long>,
    val ratesBasisPoints: Map<HouseholdBracket, List<Int>>,
    val paragraph: String,
    val sourceNote: String,
)

/**
 * The German federal states, carrying the only fact about them this app needs:
 * the Kirchensteuer rate levied on the income tax.
 *
 * Kirchensteuer is Landesrecht, not EStG — 8 % in Bayern and Baden-Württemberg,
 * 9 % in the other fourteen states. Its base is the *assessed income tax*, not
 * the income, and it is itself fully deductible as a Sonderausgabe (§10 Abs. 1
 * Nr. 4 EStG), which this app does not model: it would require the previous
 * year's payment, and getting that wrong costs more than leaving it out.
 */
enum class Bundesland(
    val displayName: String,
    val churchTaxBasisPoints: Int,
) {
    BADEN_WUERTTEMBERG("Baden-Württemberg", 800),
    BAYERN("Bayern", 800),
    BERLIN("Berlin", 900),
    BRANDENBURG("Brandenburg", 900),
    BREMEN("Bremen", 900),
    HAMBURG("Hamburg", 900),
    HESSEN("Hessen", 900),
    MECKLENBURG_VORPOMMERN("Mecklenburg-Vorpommern", 900),
    NIEDERSACHSEN("Niedersachsen", 900),
    NORDRHEIN_WESTFALEN("Nordrhein-Westfalen", 900),
    RHEINLAND_PFALZ("Rheinland-Pfalz", 900),
    SAARLAND("Saarland", 900),
    SACHSEN("Sachsen", 900),
    SACHSEN_ANHALT("Sachsen-Anhalt", 900),
    SCHLESWIG_HOLSTEIN("Schleswig-Holstein", 900),
    THUERINGEN("Thüringen", 900),
    ;

    companion object {
        /** Resolves a stored enum name back to a [Bundesland], null if unknown. */
        fun fromName(raw: String?): Bundesland? =
            raw?.let { name -> entries.firstOrNull { it.name == name } }
    }
}

/**
 * Every tariff-side constant for one assessment year, resolved via
 * [TaxYearConstants.forYear].
 *
 * @property gwgNetLimitCents §6 Abs. 2 EStG: acquisition cost, NET of any
 *   deductible input VAT, up to which a work asset may be written off in full
 *   in the year of purchase instead of being depreciated over its useful life.
 *   The Tagespauschale for home-office days deliberately does NOT live here but
 *   on its [TaxRule] in [TaxRuleTable], because it is a deduction rule rather
 *   than a tariff parameter — and because a figure the engine computes with must
 *   have exactly one home.
 */
data class TaxYearConstants(
    val taxYear: Int,
    val tariff: IncomeTaxTariff,
    val soli: SolidaritySurcharge,
    val zumutbareBelastung: ZumutbareBelastungTable,
    val gwgNetLimitCents: Long,
) {
    companion object {

        /**
         * Years with a curated constant set. Kept identical to
         * [TaxRuleTable.knownYears] on purpose — [forYear] delegates the
         * fallback decision to [TaxRuleTable.effectiveYear] so the app never
         * ends up applying 2026 rules with 2025 tariff figures.
         */
        val knownYears: Set<Int> = setOf(2025, 2026)

        /**
         * Constants for [taxYear], falling back to the closest tabulated year
         * exactly as [TaxRuleTable] does. Callers must check
         * [TaxRuleTable.isTabulated] and warn: a tariff from the wrong year is
         * off by hundreds of euros, not by rounding.
         */
        fun forYear(taxYear: Int): TaxYearConstants =
            when (TaxRuleTable.effectiveYear(taxYear)) {
                2025 -> CONSTANTS_2025
                else -> CONSTANTS_2026
            }

        /**
         * §33 Abs. 3 EStG. The table itself has not changed since 1975 and is
         * not year-indexed, but it is held per year so a future reform is a
         * one-line change in one year's entry rather than a shared edit.
         */
        private val ZUMUTBARE_BELASTUNG = ZumutbareBelastungTable(
            stepBoundariesEuro = listOf(15_340L, 51_130L),
            ratesBasisPoints = mapOf(
                HouseholdBracket.SINGLE_NO_CHILDREN to listOf(500, 600, 700),
                HouseholdBracket.JOINT_NO_CHILDREN to listOf(400, 500, 600),
                HouseholdBracket.ONE_OR_TWO_CHILDREN to listOf(200, 300, 400),
                HouseholdBracket.THREE_OR_MORE_CHILDREN to listOf(100, 100, 200),
            ),
            paragraph = "§33 Abs. 3 EStG",
            sourceNote = "https://www.gesetze-im-internet.de/estg/__33.html. " +
                "Staffelung nach BFH VI R 75/14 vom 19.01.2017: die Sätze gelten " +
                "jeweils nur für den Teil des Gesamtbetrags der Einkünfte, der die " +
                "jeweilige Stufe übersteigt.",
        )

        /** §6 Abs. 2 EStG: 800 € netto Grenze für geringwertige Wirtschaftsgüter. */
        private const val GWG_NET_LIMIT_CENTS = 80_000L

        /**
         * Curated 2025 constants.
         *
         * §32a in the Fassung des Steuerfortentwicklungsgesetzes for VZ 2025:
         * Grundfreibetrag 12.096 €, Spitzensteuersatz ab 68.481 €.
         */
        private val CONSTANTS_2025 = TaxYearConstants(
            taxYear = 2025,
            tariff = IncomeTaxTariff(
                taxYear = 2025,
                grundfreibetragCents = 1_209_600L,
                grundfreibetragJointCents = 2_419_200L,
                zones = listOf(
                    ZeroZone(fromEuro = 0L),
                    ProgressiveZone(
                        fromEuro = 12_097L,
                        referenceEuro = 12_096L,
                        quadratic = BigDecimal("932.30"),
                        linear = BigDecimal("1400"),
                        offset = BigDecimal.ZERO,
                    ),
                    ProgressiveZone(
                        fromEuro = 17_444L,
                        referenceEuro = 17_443L,
                        quadratic = BigDecimal("176.64"),
                        linear = BigDecimal("2397"),
                        offset = BigDecimal("1015.13"),
                    ),
                    ProportionalZone(
                        fromEuro = 68_481L,
                        rate = BigDecimal("0.42"),
                        subtrahend = BigDecimal("10911.92"),
                    ),
                    ProportionalZone(
                        fromEuro = 277_826L,
                        rate = BigDecimal("0.45"),
                        subtrahend = BigDecimal("19246.67"),
                    ),
                ),
                topRateFromEuro = 68_481L,
                richTaxFromEuro = 277_826L,
                paragraph = "§32a Abs. 1 EStG",
                sourceNote = "§32a EStG in der für VZ 2025 geltenden Fassung " +
                    "(Steuerfortentwicklungsgesetz vom 23.12.2024). Grundfreibetrag " +
                    "12.096 €, Spitzensteuersatz ab 68.481 €. Die Koeffizienten sind " +
                    "durch die Stetigkeit des Tarifs an den Zonengrenzen gegengeprüft.",
            ),
            soli = SolidaritySurcharge(
                taxYear = 2025,
                rateBasisPoints = 550,
                freigrenzeSingleCents = 1_995_000L,
                freigrenzeJointCents = 3_990_000L,
                milderungBasisPoints = 1190,
                paragraph = "§§3, 4 SolzG 1995",
                sourceNote = "Freigrenze VZ 2025: 19.950 € / 39.900 € festgesetzte " +
                    "Einkommensteuer (§3 Abs. 3 SolzG 1995 in der für 2025 geltenden " +
                    "Fassung). Zuschlagsatz 5,5 %, Milderungszone höchstens 11,9 % des " +
                    "Unterschiedsbetrags (§4 SolzG 1995).",
            ),
            zumutbareBelastung = ZUMUTBARE_BELASTUNG,
            gwgNetLimitCents = GWG_NET_LIMIT_CENTS,
        )

        /**
         * Curated 2026 constants.
         *
         * §32a in the Fassung ab VZ 2026: Grundfreibetrag 12.348 €,
         * Spitzensteuersatz ab 69.879 €. Cross-check from the published example
         * in the source report: 80.000 € zvE → 0,42 · 80.000 − 11.135,63 =
         * 22.464 € Einkommensteuer, Durchschnittssatz 28,1 % — matches.
         */
        private val CONSTANTS_2026 = TaxYearConstants(
            taxYear = 2026,
            tariff = IncomeTaxTariff(
                taxYear = 2026,
                grundfreibetragCents = 1_234_800L,
                grundfreibetragJointCents = 2_469_600L,
                zones = listOf(
                    ZeroZone(fromEuro = 0L),
                    ProgressiveZone(
                        fromEuro = 12_349L,
                        referenceEuro = 12_348L,
                        quadratic = BigDecimal("914.51"),
                        linear = BigDecimal("1400"),
                        offset = BigDecimal.ZERO,
                    ),
                    ProgressiveZone(
                        fromEuro = 17_800L,
                        referenceEuro = 17_799L,
                        quadratic = BigDecimal("173.10"),
                        linear = BigDecimal("2397"),
                        offset = BigDecimal("1034.87"),
                    ),
                    ProportionalZone(
                        fromEuro = 69_879L,
                        rate = BigDecimal("0.42"),
                        subtrahend = BigDecimal("11135.63"),
                    ),
                    ProportionalZone(
                        fromEuro = 277_826L,
                        rate = BigDecimal("0.45"),
                        subtrahend = BigDecimal("19470.38"),
                    ),
                ),
                topRateFromEuro = 69_879L,
                richTaxFromEuro = 277_826L,
                paragraph = "§32a Abs. 1 EStG",
                sourceNote = "https://www.gesetze-im-internet.de/estg/__32a.html " +
                    "(Fassung ab VZ 2026). Grundfreibetrag 12.348 €, " +
                    "Spitzensteuersatz ab 69.879 €, Reichensteuer ab 277.826 €.",
            ),
            soli = SolidaritySurcharge(
                taxYear = 2026,
                rateBasisPoints = 550,
                freigrenzeSingleCents = 2_035_000L,
                freigrenzeJointCents = 4_070_000L,
                milderungBasisPoints = 1190,
                paragraph = "§§3, 4 SolzG 1995",
                sourceNote = "https://www.gesetze-im-internet.de/solzg_1995/__3.html: " +
                    "Freigrenze 20.350 € bzw. 40.700 € (§32a Abs. 5/6 EStG-Fälle) " +
                    "festgesetzte Einkommensteuer. Zuschlagsatz 5,5 %, Milderungszone " +
                    "höchstens 11,9 % des Unterschiedsbetrags (§4 SolzG 1995).",
            ),
            zumutbareBelastung = ZUMUTBARE_BELASTUNG,
            gwgNetLimitCents = GWG_NET_LIMIT_CENTS,
        )
    }
}
