package de.hemati.steuerapp.tax

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Unit tests for [IncomeTaxCalculator].
 *
 * Written from the outside: every expected number is either printed in the law
 * (a Grundfreibetrag, a Freigrenze, a percentage) or is the arithmetic of a
 * published §32a formula spelled out in the test comment, never a value read
 * back out of the implementation. Where a test does compare two of the
 * calculator's own outputs it is asserting a statutory *relation* — §32a Abs. 5's
 * "twice the tax on half the income", the convexity of the tariff — and each such
 * test also carries at least one published figure, so it cannot pass on a
 * calculator that is uniformly wrong.
 *
 * Three families of test carry most of the weight:
 *  - the **anchors**, single published figures such as 2026 / 80.000 € zvE →
 *    22.464 € Einkommensteuer, which pin the whole chain end to end;
 *  - **continuity and monotonicity**, which pin the coefficients themselves. The
 *    §32a constants are chosen so the piecewise tariff has no jumps; a single
 *    mistyped digit in [TaxYearConstants] shows up as a step at a zone boundary
 *    or as a tariff that goes down as income goes up, and nothing else in the app
 *    would notice.
 *  - the **Grenzsteuersatz at the zone boundaries**, which the UI prints and which
 *    is the one figure here that cannot be obtained by differencing two
 *    assessments: within a euro of a boundary that difference is off by up to ten
 *    percentage points in either direction, and the sweeps below fail on it.
 */
class IncomeTaxCalculatorTest {

    private fun single(zvECents: Long, year: Int): Long =
        IncomeTaxCalculator.incomeTaxCents(zvECents, year, jointAssessment = false)

    private fun joint(zvECents: Long, year: Int): Long =
        IncomeTaxCalculator.incomeTaxCents(zvECents, year, jointAssessment = true)

    private fun soli(estCents: Long, year: Int, jointAssessment: Boolean = false): Long =
        IncomeTaxCalculator.solidaritySurchargeCents(estCents, year, jointAssessment)

    private fun marginal(zvECents: Long, year: Int): Int =
        IncomeTaxCalculator.burden(TaxSubject(zvECents, year)).marginalRateBasisPoints

    private fun jointMarginal(zvECents: Long, year: Int): Int =
        IncomeTaxCalculator
            .burden(TaxSubject(zvECents, year, jointAssessment = true))
            .marginalRateBasisPoints

    // ---------------- Nullzone and the euro rounding ----------------

    @Test
    fun `zero income is untaxed in every year and both assessment types`() {
        for (year in TaxYearConstants.knownYears) {
            assertEquals("single $year", 0L, single(0L, year))
            assertEquals("joint $year", 0L, joint(0L, year))

            val burden = IncomeTaxCalculator.burden(TaxSubject(0L, year))
            assertEquals(0L, burden.totalCents)
            // Both rates must survive a zero income rather than divide by it.
            assertEquals(0, burden.averageRateBasisPoints)
            assertEquals(0, burden.totalRateBasisPoints)
            assertEquals(0, burden.marginalRateBasisPoints)
        }
    }

    @Test
    fun `a negative taxable income is a loss year not a negative tax`() {
        for (year in TaxYearConstants.knownYears) {
            assertEquals(0L, single(-500_000L, year))
            assertEquals(0L, joint(-500_000L, year))
            val burden = IncomeTaxCalculator.burden(TaxSubject(-500_000L, year))
            assertEquals(0L, burden.incomeTaxCents)
            assertEquals(0L, burden.totalCents)
        }
    }

    @Test
    fun `income exactly at the Grundfreibetrag is untaxed`() {
        // 2025: 12.096 €, 2026: 12.348 € (§32a Abs. 1 Nr. 1).
        assertEquals(1_209_600L, TaxYearConstants.forYear(2025).tariff.grundfreibetragCents)
        assertEquals(1_234_800L, TaxYearConstants.forYear(2026).tariff.grundfreibetragCents)
        for (year in TaxYearConstants.knownYears) {
            val gfb = TaxYearConstants.forYear(year).tariff.grundfreibetragCents
            assertEquals("Grundfreibetrag $year", 0L, single(gfb, year))
        }
    }

    @Test
    fun `just above the Grundfreibetrag the 14 percent entry rate applies`() {
        for (year in TaxYearConstants.knownYears) {
            val gfb = TaxYearConstants.forYear(year).tariff.grundfreibetragCents

            // The entry rate is 14 %, so the first euro above the Grundfreibetrag
            // is taxed at 0,14 € — and §32a Abs. 1 Satz 6 rounds the assessed tax
            // DOWN to a full euro, so the assessment is still 0 €.
            assertEquals("first euro above GFB $year", 0L, single(gfb + 100L, year))

            // It takes 8 € of income for 14 % to reach one full euro
            // (8 × 0,14 = 1,12 €), which is where the first cent of tax appears.
            assertEquals("eighth euro above GFB $year", 100L, single(gfb + 800L, year))

            // The rate itself is 14 % from the very first euro, visible on the
            // unrounded tariff even where the assessed amount is still zero.
            val burden = IncomeTaxCalculator.burden(TaxSubject(gfb + 100L, year))
            assertEquals("entry rate $year", 1400, burden.marginalRateBasisPoints)
        }
    }

    // ---------------- Published anchors ----------------

    @Test
    fun `2026 zvE of 80000 euro yields 22464 euro income tax`() {
        // 42 % zone: 0,42 · 80.000 − 11.135,63 = 22.464,37 → abgerundet 22.464 €.
        assertEquals(2_246_400L, single(8_000_000L, 2026))
    }

    @Test
    fun `2026 zvE of 80000 euro has a 28 percent average and 42 percent marginal rate`() {
        val burden = IncomeTaxCalculator.burden(TaxSubject(8_000_000L, 2026))
        // 22.464 / 80.000 = 28,08 % Durchschnittssteuersatz.
        assertEquals(2808, burden.averageRateBasisPoints)
        // Spitzensteuersatz 42 % on the next euro.
        assertEquals(4200, burden.marginalRateBasisPoints)
        // Including the Solidaritätszuschlag the total burden is 28,39 % —
        // the average rate stays income-tax-only so it matches tariff tables.
        assertEquals(2839, burden.totalRateBasisPoints)
        assertTrue(burden.totalRateBasisPoints > burden.averageRateBasisPoints)
    }

    @Test
    fun `2025 zvE at the start of the 42 percent zone yields 17850 euro`() {
        // Spitzensteuersatz ab 68.481 €: 0,42 · 68.481 − 10.911,92 = 17.850,10
        // → abgerundet 17.850 €.
        assertEquals(1_785_000L, single(6_848_100L, 2025))
    }

    @Test
    fun `2026 zvE of 300000 euro is assessed in the 45 percent zone`() {
        // Reichensteuer ab 277.826 €: 0,45 · 300.000 − 19.470,38 = 115.529,62
        // → abgerundet 115.529 €.
        assertEquals(11_552_900L, single(30_000_000L, 2026))
        val burden = IncomeTaxCalculator.burden(TaxSubject(30_000_000L, 2026))
        assertEquals(4500, burden.marginalRateBasisPoints)
    }

    @Test
    fun `2025 zvE of 300000 euro is assessed in the 45 percent zone`() {
        // 0,45 · 300.000 − 19.246,67 = 115.753,33 → abgerundet 115.753 €.
        assertEquals(11_575_300L, single(30_000_000L, 2025))
        val burden = IncomeTaxCalculator.burden(TaxSubject(30_000_000L, 2025))
        assertEquals(4500, burden.marginalRateBasisPoints)
    }

    // ---------------- The Grenzsteuersatz the UI prints ----------------

    @Test
    fun `the marginal rate is the statutory zone rate, also one euro below a boundary`() {
        // 42 % from the first euro of the Spitzensteuersatz zone — and equally on
        // the LAST euro below it, because §32a's coefficients are chosen so the
        // slope is continuous there. Differencing two tariff values across that
        // boundary instead yields 3.259 bp for 2025 and 4.870 bp for 2026, and
        // there is no provision of the EStG either figure could come from.
        assertEquals(4200, marginal(6_848_000L, 2025)) // 68.480 €
        assertEquals(4200, marginal(6_848_100L, 2025)) // 68.481 €, Zonenanfang
        assertEquals(4200, marginal(6_987_800L, 2026)) // 69.878 €
        assertEquals(4200, marginal(6_987_900L, 2026)) // 69.879 €, Zonenanfang

        // 45 % Reichensteuer from 277.826 € in both years, 42 % on the euro below.
        for (year in TaxYearConstants.knownYears) {
            assertEquals("42 % below 277.826 € ($year)", 4200, marginal(27_782_500L, year))
            assertEquals("45 % Reichensteuer ($year)", 4500, marginal(27_782_600L, year))
        }

        // The same continuity one zone lower, where the statute states the answer
        // outright: the slope at the end of the first progression zone is the 2.397
        // that §32a prints as the linear coefficient of the second zone. A tariff
        // whose printed 2.397 and whose computed slope disagreed would mean one of
        // the two coefficients had been mistyped.
        assertEquals(2397, marginal(1_744_300L, 2025)) // 17.443 €
        assertEquals(2397, marginal(1_744_400L, 2025)) // 17.444 €, Zonenanfang
        assertEquals(2397, marginal(1_779_900L, 2026)) // 17.799 €
        assertEquals(2397, marginal(1_780_000L, 2026)) // 17.800 €, Zonenanfang
    }

    @Test
    fun `the marginal rate is zero on the last untaxed euro and 14 percent above it`() {
        for (year in TaxYearConstants.knownYears) {
            val gfb = TaxYearConstants.forYear(year).tariff.grundfreibetragCents

            // At the Grundfreibetrag one more euro of DEDUCTION removes an untaxed
            // euro and is worth nothing, so the rate printed beside it must be 0 %,
            // not the 14 % the euro above would have borne. The two assertions
            // together are the point: the rate and the saving must not disagree.
            assertEquals("at the Grundfreibetrag ($year)", 0, marginal(gfb, year))
            assertEquals(
                "a deduction at the Grundfreibetrag is worth nothing ($year)",
                0L,
                IncomeTaxCalculator.savingFromDeductionCents(TaxSubject(gfb, year), 100_000L),
            )

            // Cents inside that last free euro are still the Nullzone: §32a only
            // ever sees the floored euro, so 12.348,99 € is the last untaxed euro
            // and not an undefined point between two zones.
            assertEquals("99 ct into the last free euro ($year)", 0, marginal(gfb + 99L, year))

            // 14 % Eingangssteuersatz from the first euro above it, for the whole
            // euro rather than only at its start.
            assertEquals("first taxed euro ($year)", 1400, marginal(gfb + 100L, year))
            assertEquals("first taxed euro, 99 ct in ($year)", 1400, marginal(gfb + 199L, year))
        }
    }

    @Test
    fun `the marginal rate rises with income and never exceeds the top rate`() {
        // §32a is convex, so its slope can only rise, and it is bounded by the
        // 45 % Reichensteuersatz. A rate obtained by differencing violates both at
        // every zone boundary: the two printed formulas meet only to within a few
        // cents, and over a one-euro step that gap becomes ten percentage points of
        // reported tax — downwards on one side of the boundary, upwards on the
        // other. The windows are dense because a defect three euros wide is
        // invisible to a 500 € sweep.
        val windows = listOf(11_000L..20_000L, 67_000L..71_000L, 277_000L..278_500L)
        for (year in TaxYearConstants.knownYears) {
            var previous = 0
            for (window in windows) {
                for (euro in window) {
                    val rate = marginal(euro * 100L, year)
                    assertTrue("$year: $rate bp above 45 % at $euro €", rate <= 4500)
                    assertTrue("$year: rate fell to $rate bp at $euro €", rate >= previous)
                    previous = rate
                }
            }
        }
    }

    @Test
    fun `the joint marginal rate is the single rate at half the joint income`() {
        // §32a Abs. 5: the couple climbs the progression once, at half speed, so the
        // next euro is taxed at the rate a single earner on half the joint income
        // pays. 160.000 € jointly is the 80.000 € anchor twice over.
        assertEquals(4200, jointMarginal(16_000_000L, 2026))
        for (year in TaxYearConstants.knownYears) {
            for (zvE in listOf(2_000_000L, 5_000_000L, 10_000_000L, 16_000_000L, 60_000_000L)) {
                assertEquals(
                    "$zvE cents ($year)",
                    marginal(zvE / 2L, year),
                    jointMarginal(zvE, year),
                )
            }
        }
    }

    // ---------------- Coefficient integrity: continuity and monotonicity ----------------

    @Test
    fun `the tariff has no step at any zone boundary`() {
        // The statute picks the coefficients so the piecewise function is
        // continuous. With the mandatory downward rounding to full euros, a
        // continuous tariff can differ by at most one euro between the last euro
        // of one zone and the first euro of the next. A mistyped coefficient
        // produces a step of many euros.
        for (year in TaxYearConstants.knownYears) {
            val zones = TaxYearConstants.forYear(year).tariff.zones
            for (zone in zones.drop(1)) {
                val boundary = zone.fromEuro
                val atBoundary = single(boundary * 100L, year)
                val justBelow = single((boundary - 1L) * 100L, year)
                val step = atBoundary - justBelow
                assertTrue(
                    "step of $step cents at boundary $boundary ($year)",
                    step in 0L..100L,
                )
            }
        }
    }

    @Test
    fun `the tariff never decreases as income rises`() {
        for (year in TaxYearConstants.knownYears) {
            // Coarse sweep over the whole relevant range, every 500 €.
            var previous = -1L
            var euro = 0L
            while (euro <= 300_000L) {
                val tax = single(euro * 100L, year)
                assertTrue("$year: tax fell at $euro €", tax >= previous)
                previous = tax
                euro += 500L
            }

            // Dense sweep, every single euro across both progression zones —
            // the coarse sweep can step over a defect that only spans a few euros.
            previous = -1L
            for (dense in 11_000L..20_000L) {
                val tax = single(dense * 100L, year)
                assertTrue("$year: tax fell at $dense €", tax >= previous)
                previous = tax
            }
        }
    }

    @Test
    fun `the assessed income tax is always a whole number of euros`() {
        // §32a Abs. 1 Satz 6. Cent amounts here would mean the rounding was lost.
        for (year in TaxYearConstants.knownYears) {
            var euro = 0L
            while (euro <= 300_000L) {
                // Deliberately odd cent amounts, which must not survive.
                val zvE = euro * 100L + 37L
                assertEquals("single $euro € ($year)", 0L, single(zvE, year) % 100L)
                assertEquals("joint $euro € ($year)", 0L, joint(zvE, year) % 100L)
                euro += 1_000L
            }
        }
    }

    // ---------------- Ehegattensplitting ----------------

    @Test
    fun `joint tax is exactly twice the single tax on half the income`() {
        // §32a Abs. 5 EStG.
        for (year in TaxYearConstants.knownYears) {
            for (zvE in listOf(0L, 2_000_000L, 4_000_000L, 10_000_000L, 16_000_000L, 60_000_000L)) {
                assertEquals(
                    "$zvE cents ($year)",
                    2L * single(zvE / 2L, year),
                    joint(zvE, year),
                )
            }
        }
        // Concretely: 160.000 € joint in 2026 is two times the 80.000 € anchor.
        assertEquals(2L * 2_246_400L, joint(16_000_000L, 2026))
    }

    @Test
    fun `the joint Grundfreibetrag is exactly twice the single one`() {
        // This is a consequence of the doubling in §32a Abs. 5, not a separate
        // statutory figure: 2 · tarif(0) = 0 up to twice the single allowance.
        for (year in TaxYearConstants.knownYears) {
            val tariff = TaxYearConstants.forYear(year).tariff
            assertEquals(
                "joint Grundfreibetrag $year",
                2L * tariff.grundfreibetragCents,
                tariff.grundfreibetragJointCents,
            )
            assertEquals(0L, joint(tariff.grundfreibetragJointCents, year))
            // 16 € above puts each half 8 € above the single allowance, where the
            // 14 % entry rate first reaches a full euro — 2 × 1 € = 2 €.
            assertEquals(200L, joint(tariff.grundfreibetragJointCents + 1_600L, year))
        }
        // 2025: 24.192 €, 2026: 24.696 €.
        assertEquals(0L, joint(2_419_200L, 2025))
        assertEquals(0L, joint(2_469_600L, 2026))
    }

    @Test
    fun `joint assessment never costs more than separate assessment`() {
        // The Splittingvorteil follows from the convexity of the tariff; if it
        // ever reversed, the halving and the doubling would be applied in the
        // wrong order.
        for (year in TaxYearConstants.knownYears) {
            var euro = 0L
            while (euro <= 300_000L) {
                val cents = euro * 100L
                assertTrue(
                    "$year: splitting was worse at $euro €",
                    joint(cents, year) <= single(cents, year),
                )
                euro += 500L
            }
        }
    }

    // ---------------- Solidaritätszuschlag ----------------

    @Test
    fun `no surcharge while the assessed tax stays within the Freigrenze`() {
        val freigrenze = TaxYearConstants.forYear(2026).soli.freigrenzeSingleCents
        assertEquals(2_035_000L, freigrenze) // 20.350 € festgesetzte Einkommensteuer
        assertEquals(0L, soli(freigrenze, 2026))
        assertEquals(0L, soli(freigrenze - 100L, 2026))
        assertEquals(0L, soli(0L, 2026))

        // 2026, zvE 74.000 €: 0,42 · 74.000 − 11.135,63 = 19.944,37 → 19.944 €,
        // below the 20.350 € Freigrenze, so no surcharge at all.
        val burden = IncomeTaxCalculator.burden(TaxSubject(7_400_000L, 2026))
        assertEquals(1_994_400L, burden.incomeTaxCents)
        assertEquals(0L, burden.solidaritySurchargeCents)
        assertEquals(burden.incomeTaxCents, burden.totalCents)
    }

    @Test
    fun `the first euros of tax above the Freigrenze bear only the Milderungszone rate`() {
        // The Freigrenze must be EXCEEDED (§3 Abs. 3 SolzG), and §4 Satz 2 then
        // charges 11,9 % of the excess — not 5,5 % of the whole assessed tax, which
        // would make a single euro of income cost 1.119 € of surcharge. The cheapest
        // way to get this wrong is an inclusive/exclusive slip on the threshold, so
        // it is pinned from both sides: the Freigrenze itself is already covered
        // above, here is the first cent beyond it.
        for (year in TaxYearConstants.knownYears) {
            val freigrenze = TaxYearConstants.forYear(year).soli.freigrenzeSingleCents
            assertEquals("one cent above ($year)", 0L, soli(freigrenze + 1L, year))
            assertEquals("one euro above ($year)", 11L, soli(freigrenze + 100L, year))
            assertEquals("ten euros above ($year)", 119L, soli(freigrenze + 1_000L, year))
        }
    }

    @Test
    fun `in the Milderungszone the surcharge is a fraction of 5,5 percent`() {
        // 2026, zvE 75.000 €: 0,42 · 75.000 − 11.135,63 = 20.364,37 → 20.364 €,
        // i.e. 14 € above the Freigrenze. §4 Satz 2 SolzG caps the surcharge at
        // 11,9 % of those 14 € = 1,66 €, far below 5,5 % of 20.364 € = 1.120,02 €.
        val burden = IncomeTaxCalculator.burden(TaxSubject(7_500_000L, 2026))
        assertEquals(2_036_400L, burden.incomeTaxCents)
        assertEquals(166L, burden.solidaritySurchargeCents)

        val fullRate = burden.incomeTaxCents * 550L / 10_000L
        assertEquals(112_002L, fullRate)
        assertTrue(burden.solidaritySurchargeCents * 100L < fullRate)
    }

    @Test
    fun `well above the Milderungszone the surcharge is exactly 5,5 percent`() {
        val soliConstants = TaxYearConstants.forYear(2026).soli
        assertEquals(550, soliConstants.rateBasisPoints)

        // 2026, zvE 300.000 € → 115.529 € Einkommensteuer, far past the end of
        // the Milderungszone at 20.350 · 119/64 = 37.838,28 €.
        val burden = IncomeTaxCalculator.burden(TaxSubject(30_000_000L, 2026))
        assertEquals(11_552_900L, burden.incomeTaxCents)
        assertEquals(
            burden.incomeTaxCents * soliConstants.rateBasisPoints / 10_000L,
            burden.solidaritySurchargeCents,
        )
        assertEquals(635_409L, burden.solidaritySurchargeCents) // 5,5 % von 115.529 €
    }

    @Test
    fun `the surcharge is continuous where the Milderungszone ends`() {
        // The two limbs meet where 0,055 · est = 0,119 · (est − F), i.e. at
        // est = F · 119/64. That is the end of the Milderungszone: below it the
        // 11,9 % limb binds, above it the flat 5,5 %.
        for (year in TaxYearConstants.knownYears) {
            val soliConstants = TaxYearConstants.forYear(year).soli
            val freigrenze = soliConstants.freigrenzeSingleCents
            val crossover = freigrenze * 119L / 64L

            val fullLimb = crossover * soliConstants.rateBasisPoints / 10_000L
            val milderungLimb =
                (crossover - freigrenze) * soliConstants.milderungBasisPoints / 10_000L
            assertTrue(
                "limbs differ by ${abs(fullLimb - milderungLimb)} cents at the " +
                    "crossover ($year)",
                abs(fullLimb - milderungLimb) <= 2L,
            )
            assertEquals("at the crossover ($year)", fullLimb, soli(crossover, year))

            // One euro below, the Milderungszone limb is the binding one …
            val below = crossover - 100L
            assertEquals(
                "one euro below the crossover ($year)",
                (below - freigrenze) * soliConstants.milderungBasisPoints / 10_000L,
                soli(below, year),
            )
            // … and one euro above, the flat rate is.
            val above = crossover + 100L
            assertEquals(
                "one euro above the crossover ($year)",
                above * soliConstants.rateBasisPoints / 10_000L,
                soli(above, year),
            )
        }
    }

    @Test
    fun `joint assessment doubles the Freigrenze of the surcharge`() {
        val soliConstants = TaxYearConstants.forYear(2026).soli
        assertEquals(
            2L * soliConstants.freigrenzeSingleCents,
            soliConstants.freigrenzeJointCents,
        )
        // 30.000 € festgesetzte Einkommensteuer: above the single Freigrenze of
        // 20.350 €, still below the joint one of 40.700 €.
        val est = 3_000_000L
        assertTrue(soli(est, 2026, jointAssessment = false) > 0L)
        assertEquals(0L, soli(est, 2026, jointAssessment = true))
    }

    @Test
    fun `the surcharge never decreases as the assessed tax rises`() {
        for (year in TaxYearConstants.knownYears) {
            var previous = -1L
            var est = 0L
            while (est <= 6_000_000L) {
                val amount = soli(est, year)
                assertTrue("$year: surcharge fell at $est cents", amount >= previous)
                previous = amount
                est += 5_000L
            }
        }
    }

    // ---------------- Kirchensteuer ----------------

    @Test
    fun `church tax is 9 percent of the income tax outside Bayern and Baden-Wuerttemberg`() {
        val est = single(8_000_000L, 2026) // 22.464 €
        // 9 % von 22.464 € = 2.021,76 €.
        for (land in listOf(
            Bundesland.NORDRHEIN_WESTFALEN,
            Bundesland.BERLIN,
            Bundesland.SACHSEN,
        )) {
            assertEquals(900, land.churchTaxBasisPoints)
            assertEquals(
                land.name,
                202_176L,
                IncomeTaxCalculator.churchTaxCents(est, land, churchTaxLiable = true),
            )
        }
    }

    @Test
    fun `church tax is 8 percent in Bayern and Baden-Wuerttemberg`() {
        val est = single(8_000_000L, 2026)
        // 8 % von 22.464 € = 1.797,12 €.
        for (land in listOf(Bundesland.BAYERN, Bundesland.BADEN_WUERTTEMBERG)) {
            assertEquals(800, land.churchTaxBasisPoints)
            assertEquals(
                land.name,
                179_712L,
                IncomeTaxCalculator.churchTaxCents(est, land, churchTaxLiable = true),
            )
        }
    }

    @Test
    fun `no church tax without membership or without a known Bundesland`() {
        val est = single(8_000_000L, 2026)
        assertEquals(
            0L,
            IncomeTaxCalculator.churchTaxCents(
                est,
                Bundesland.NORDRHEIN_WESTFALEN,
                churchTaxLiable = false,
            ),
        )
        // An unknown Bundesland must not default to 9 % — that would invent a
        // liability the user never stated.
        assertEquals(0L, IncomeTaxCalculator.churchTaxCents(est, null, churchTaxLiable = true))
        assertEquals(
            0L,
            IncomeTaxCalculator.burden(TaxSubject(8_000_000L, 2026)).churchTaxCents,
        )
    }

    @Test
    fun `an absurd assessed tax does not wrap around into a nonsense annex tax`() {
        // Not a realistic figure — a regression pin on the arithmetic, in round
        // numbers so the expectations are readable. The zvE comes from a number the
        // user types, and `est · bp / 10.000` as a single product wraps a Long above
        // roughly 1,7 · 10^14 € of assessed tax, which would print as a plausible or
        // even negative euro amount rather than as an obviously impossible one.
        val absurd = 900_000_000_000_000_000L // 9 · 10^15 €
        // 8 % of it, exactly — the amount is a multiple of 10.000 cents.
        assertEquals(
            72_000_000_000_000_000L,
            IncomeTaxCalculator.churchTaxCents(absurd, Bundesland.BAYERN, churchTaxLiable = true),
        )
        // 5,5 %: far past the Milderungszone, so the flat rate is the binding limb.
        assertEquals(49_500_000_000_000_000L, soli(absurd, 2026))
    }

    // ---------------- The assembled burden ----------------

    @Test
    fun `the total burden is the sum of its three components`() {
        val burden = IncomeTaxCalculator.burden(
            TaxSubject(
                taxableIncomeCents = 8_000_000L,
                taxYear = 2026,
                jointAssessment = false,
                bundesland = Bundesland.NORDRHEIN_WESTFALEN,
                churchTaxLiable = true,
            ),
        )
        assertEquals(2_246_400L, burden.incomeTaxCents)
        assertEquals(25_156L, burden.solidaritySurchargeCents) // 11,9 % Milderungszone
        assertEquals(202_176L, burden.churchTaxCents) // 9 % Kirchensteuer
        assertEquals(2_473_732L, burden.totalCents)
        assertEquals(
            burden.incomeTaxCents + burden.solidaritySurchargeCents + burden.churchTaxCents,
            burden.totalCents,
        )
    }

    @Test
    fun `every component of the burden is a non-negative whole cent amount`() {
        var euro = 0L
        while (euro <= 300_000L) {
            for (year in TaxYearConstants.knownYears) {
                val burden = IncomeTaxCalculator.burden(
                    TaxSubject(
                        taxableIncomeCents = euro * 100L + 49L,
                        taxYear = year,
                        jointAssessment = euro % 1_000L == 0L,
                        bundesland = Bundesland.BAYERN,
                        churchTaxLiable = true,
                    ),
                )
                assertTrue(burden.incomeTaxCents >= 0L)
                assertTrue(burden.solidaritySurchargeCents >= 0L)
                assertTrue(burden.churchTaxCents >= 0L)
                assertEquals("whole euros at $euro € ($year)", 0L, burden.incomeTaxCents % 100L)
                assertEquals(
                    burden.incomeTaxCents +
                        burden.solidaritySurchargeCents +
                        burden.churchTaxCents,
                    burden.totalCents,
                )
                assertTrue(burden.averageRateBasisPoints in 0..4_500)
                assertTrue(burden.marginalRateBasisPoints in 0..4_500)
            }
            euro += 2_500L
        }
    }

    @Test
    fun `an unknown tax year falls back to a tabulated tariff and is flagged`() {
        for (year in TaxYearConstants.knownYears) {
            val exact = IncomeTaxCalculator.burden(TaxSubject(8_000_000L, year))
            assertTrue("tabulated year $year", exact.taxYearIsExact)
            assertEquals(year, exact.taxYearUsed)
        }
        val past = IncomeTaxCalculator.burden(TaxSubject(8_000_000L, 2019))
        assertFalse(past.taxYearIsExact)
        assertEquals(2025, past.taxYearUsed)
        // 2025 on the same 80.000 €: 0,42 · 80.000 − 10.911,92 = 22.688,08 →
        // 22.688 €. It differs from the 2026 figure by 224 €, which is why the
        // fallback direction has to be pinned and not just flagged.
        assertEquals(2_268_800L, past.incomeTaxCents)

        val future = IncomeTaxCalculator.burden(TaxSubject(8_000_000L, 2030))
        assertFalse(future.taxYearIsExact)
        assertEquals(2026, future.taxYearUsed)
        // The fallback must really apply the 2026 tariff, not merely label it — and
        // against the published 2026 figure for 80.000 € zvE rather than against
        // this calculator's own output, which would agree with itself whatever the
        // fallback did.
        assertEquals(2_246_400L, future.incomeTaxCents)
        assertEquals(4200, future.marginalRateBasisPoints)
    }

    // ---------------- What a deduction is actually worth ----------------

    @Test
    fun `the Arbeitnehmer-Pauschbetrag saves 42 percent of itself in the top zone`() {
        // 2026, zvE 80.000 €, deduction €1.230: the zvE falls to 78.770 €,
        // 0,42 · 78.770 − 11.135,63 = 21.947,77 → 21.947 €. The income tax alone
        // drops by 517 € (0,42 · 1.230 = 516,60 €, and the downward rounding of
        // both assessments lands it on 517 €).
        assertEquals(51_700L, single(8_000_000L, 2026) - single(7_877_000L, 2026))

        // On top of that the Solidaritätszuschlag falls from 251,56 € to 190,04 €.
        val subject = TaxSubject(8_000_000L, 2026)
        val saving = IncomeTaxCalculator.savingFromDeductionCents(subject, 123_000L)
        assertEquals(57_852L, saving)
        assertTrue("the annex taxes must add to the saving", saving > 51_700L)

        // And a church member saves 9 % of the income-tax reduction as well.
        val churchMember = subject.copy(
            bundesland = Bundesland.NORDRHEIN_WESTFALEN,
            churchTaxLiable = true,
        )
        assertEquals(
            57_852L + 51_700L * 900L / 10_000L,
            IncomeTaxCalculator.savingFromDeductionCents(churchMember, 123_000L),
        )
    }

    @Test
    fun `a deduction below the Grundfreibetrag is worth exactly nothing`() {
        // The honest case this app exists to get right: someone who owes no
        // income tax gets nothing back for a receipt, however deductible.
        for (year in TaxYearConstants.knownYears) {
            val gfb = TaxYearConstants.forYear(year).tariff.grundfreibetragCents
            assertEquals(
                "well below the Grundfreibetrag ($year)",
                0L,
                IncomeTaxCalculator.savingFromDeductionCents(
                    TaxSubject(1_000_000L, year),
                    123_000L,
                ),
            )
            assertEquals(
                "exactly at the Grundfreibetrag ($year)",
                0L,
                IncomeTaxCalculator.savingFromDeductionCents(TaxSubject(gfb, year), 123_000L),
            )
        }
    }

    @Test
    fun `a deduction larger than the income is worth the whole burden and no more`() {
        val subject = TaxSubject(
            taxableIncomeCents = 8_000_000L,
            taxYear = 2026,
            bundesland = Bundesland.BAYERN,
            churchTaxLiable = true,
        )
        val burden = IncomeTaxCalculator.burden(subject)
        assertEquals(
            burden.totalCents,
            IncomeTaxCalculator.savingFromDeductionCents(subject, 8_000_000L),
        )
        // Clamped at zero income, so an absurd deduction cannot go further.
        assertEquals(
            burden.totalCents,
            IncomeTaxCalculator.savingFromDeductionCents(subject, 500_000_000L),
        )
        assertEquals(0L, IncomeTaxCalculator.savingFromDeductionCents(subject, 0L))
        assertEquals(0L, IncomeTaxCalculator.savingFromDeductionCents(subject, -123_000L))
    }

    @Test
    fun `a saving is never negative and never exceeds the burden it removes`() {
        var euro = 0L
        while (euro <= 300_000L) {
            for (year in TaxYearConstants.knownYears) {
                for (jointly in listOf(false, true)) {
                    val subject = TaxSubject(
                        taxableIncomeCents = euro * 100L,
                        taxYear = year,
                        jointAssessment = jointly,
                        bundesland = Bundesland.NORDRHEIN_WESTFALEN,
                        churchTaxLiable = true,
                    )
                    val saving = IncomeTaxCalculator.savingFromDeductionCents(subject, 173_800L)
                    assertTrue("negative saving at $euro € ($year)", saving >= 0L)
                    assertTrue(
                        "saving exceeds the burden at $euro € ($year)",
                        saving <= IncomeTaxCalculator.burden(subject).totalCents,
                    )
                }
            }
            euro += 2_500L
        }
    }
}
