package de.hemati.steuerapp.tax

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for the §33 Abs. 3 EStG zumutbare Belastung.
 *
 * The load-bearing property is the *stepwise* computation of BFH VI R 75/14
 * (19.01.2017): every rate touches only its own slice of the Gesamtbetrag der
 * Einkünfte. The pre-2017 flat reading produces a higher threshold and thus a
 * smaller deduction, so the tests below not only pin the stepwise figure but
 * also assert that it stays strictly below the flat one — a regression to the
 * old reading would still look like a plausible Euro amount in the UI.
 */
class ZumutbareBelastungTest {

    /** 60.000 € Gesamtbetrag der Einkünfte, the worked example's income. */
    private val income60k = 6_000_000L

    /** 15.340 € — the first step boundary of the statutory table. */
    private val firstBoundary = 1_534_000L

    /** 51.130 € — the second step boundary of the statutory table. */
    private val secondBoundary = 5_113_000L

    /**
     * One row of the §33 Abs. 3 table worked out by hand: a household bracket, a
     * Gesamtbetrag der Einkünfte, and the threshold the statute produces for it.
     */
    private data class PublishedCase(
        val bracket: HouseholdBracket,
        val incomeCents: Long,
        val expectedThresholdCents: Long,
    )

    // ---------------- The stepwise computation ----------------

    @Test
    fun `married with two children and 60000 euro income owes 173530 cents`() {
        // 2 % of the first 15.340 €      =   306,80 €
        // 3 % of the next  35.790 €      = 1.073,70 €
        // 4 % of the remaining 8.870 €   =   354,80 €
        //                                  ----------
        //                                  1.735,30 €
        val actual = ZumutbareBelastung.thresholdCents(
            income60k,
            2025,
            HouseholdBracket.ONE_OR_TWO_CHILDREN,
        )
        assertEquals(173_530L, actual)
    }

    @Test
    fun `stepwise threshold stays below the pre-2017 flat reading`() {
        // The old practice applied the top rate to the whole income: 4 % of
        // 60.000 € = 2.400 €. That robs the taxpayer of 664,70 € of deduction.
        val stepwise = ZumutbareBelastung.thresholdCents(
            income60k,
            2025,
            HouseholdBracket.ONE_OR_TWO_CHILDREN,
        )
        val flat = income60k * 400L / 10_000L
        assertEquals(240_000L, flat)
        assertTrue("stepwise must be smaller than the flat reading", stepwise < flat)
        assertEquals(66_470L, flat - stepwise)

        // Not a peculiarity of one bracket: above the first boundary the flat
        // reading is worse for every household.
        val table = TaxYearConstants.forYear(2025).zumutbareBelastung
        for (bracket in HouseholdBracket.entries) {
            val topRate = table.ratesBasisPoints.getValue(bracket).last().toLong()
            val flatForBracket = income60k * topRate / 10_000L
            assertTrue(
                "flat reading must exceed the stepwise one for $bracket",
                ZumutbareBelastung.thresholdCents(income60k, 2025, bracket) < flatForBracket,
            )
        }
    }

    @Test
    fun `income exactly at the first boundary uses only the first rate`() {
        assertEquals(
            76_700L, // 5 % of 15.340 €
            ZumutbareBelastung.thresholdCents(
                firstBoundary,
                2025,
                HouseholdBracket.SINGLE_NO_CHILDREN,
            ),
        )
        assertEquals(
            61_360L, // 4 %
            ZumutbareBelastung.thresholdCents(
                firstBoundary,
                2025,
                HouseholdBracket.JOINT_NO_CHILDREN,
            ),
        )
        assertEquals(
            30_680L, // 2 %
            ZumutbareBelastung.thresholdCents(
                firstBoundary,
                2025,
                HouseholdBracket.ONE_OR_TWO_CHILDREN,
            ),
        )
        assertEquals(
            15_340L, // 1 %
            ZumutbareBelastung.thresholdCents(
                firstBoundary,
                2025,
                HouseholdBracket.THREE_OR_MORE_CHILDREN,
            ),
        )
    }

    @Test
    fun `income exactly at the second boundary uses the first two rates only`() {
        // Single: 5 % of 15.340 € + 6 % of 35.790 € = 767,00 € + 2.147,40 €.
        assertEquals(
            291_440L,
            ZumutbareBelastung.thresholdCents(
                secondBoundary,
                2025,
                HouseholdBracket.SINGLE_NO_CHILDREN,
            ),
        )
        assertEquals(
            240_310L,
            ZumutbareBelastung.thresholdCents(
                secondBoundary,
                2025,
                HouseholdBracket.JOINT_NO_CHILDREN,
            ),
        )
        assertEquals(
            138_050L,
            ZumutbareBelastung.thresholdCents(
                secondBoundary,
                2025,
                HouseholdBracket.ONE_OR_TWO_CHILDREN,
            ),
        )
        // 1 % of 15.340 € + 1 % of 35.790 € = 511,30 €.
        assertEquals(
            51_130L,
            ZumutbareBelastung.thresholdCents(
                secondBoundary,
                2025,
                HouseholdBracket.THREE_OR_MORE_CHILDREN,
            ),
        )
    }

    @Test
    fun `the next rate applies only to the amount above the boundary`() {
        // 15.340 € + 100 €. Stepwise: 306,80 € + 3 % of 100 € = 309,80 €.
        // Applying 3 % to the whole 15.440 € would give 463,20 €.
        assertEquals(
            30_980L,
            ZumutbareBelastung.thresholdCents(
                firstBoundary + 10_000L,
                2025,
                HouseholdBracket.ONE_OR_TWO_CHILDREN,
            ),
        )
    }

    @Test
    fun `brackets are ordered so children and splitting always lower the burden`() {
        val single = ZumutbareBelastung.thresholdCents(
            income60k,
            2025,
            HouseholdBracket.SINGLE_NO_CHILDREN,
        )
        val joint = ZumutbareBelastung.thresholdCents(
            income60k,
            2025,
            HouseholdBracket.JOINT_NO_CHILDREN,
        )
        val twoKids = ZumutbareBelastung.thresholdCents(
            income60k,
            2025,
            HouseholdBracket.ONE_OR_TWO_CHILDREN,
        )
        val manyKids = ZumutbareBelastung.thresholdCents(
            income60k,
            2025,
            HouseholdBracket.THREE_OR_MORE_CHILDREN,
        )
        assertEquals(353_530L, single)
        assertEquals(293_530L, joint)
        assertEquals(173_530L, twoKids)
        assertEquals(68_870L, manyKids)
        assertTrue(single > joint)
        assertTrue(joint > twoKids)
        assertTrue(twoKids > manyKids)
    }

    @Test
    fun `threshold never decreases with rising income and never exceeds it`() {
        // Guards the step arithmetic: a mis-set lower bound or a double-counted
        // slice shows up as a dip or an overshoot somewhere in the sweep.
        for (bracket in HouseholdBracket.entries) {
            var previous = 0L
            for (income in 0L..8_000_000L step 9_997L) {
                val threshold = ZumutbareBelastung.thresholdCents(income, 2025, bracket)
                assertTrue(
                    "threshold dipped at $income for $bracket",
                    threshold >= previous,
                )
                assertTrue(
                    "threshold exceeded the income at $income for $bracket",
                    threshold <= income,
                )
                previous = threshold
            }
        }
    }

    @Test
    fun `integer division floors the threshold in the taxpayer's favour`() {
        // 2 % of 100,01 € is exactly 2,0002 € — the floored 2,00 € is two
        // hundredths of a cent LOWER, i.e. two hundredths more deduction.
        assertEquals(
            200L,
            ZumutbareBelastung.thresholdCents(
                10_001L,
                2025,
                HouseholdBracket.ONE_OR_TWO_CHILDREN,
            ),
        )
    }

    @Test
    fun `zero income carries no burden so the whole expense deducts`() {
        for (bracket in HouseholdBracket.entries) {
            assertEquals(0L, ZumutbareBelastung.thresholdCents(0L, 2025, bracket))
        }
        val result = ZumutbareBelastung.apply(
            expensesCents = 50_000L,
            totalIncomeCents = 0L,
            taxYear = 2025,
            bracket = HouseholdBracket.SINGLE_NO_CHILDREN,
        )
        assertEquals(0L, result.thresholdCents)
        assertEquals(50_000L, result.deductibleCents)
        assertEquals(0L, result.notDeductibleCents)
    }

    @Test
    fun `a negative income yields no burden`() {
        // A loss year: there is no income to bear the expenses out of.
        for (bracket in HouseholdBracket.entries) {
            assertEquals(0L, ZumutbareBelastung.thresholdCents(-1_000_000L, 2025, bracket))
        }
    }

    // ---------------- apply(): the split and its wording ----------------

    @Test
    fun `expenses above the threshold deduct only with their excess`() {
        val result = ZumutbareBelastung.apply(
            expensesCents = 200_000L,
            totalIncomeCents = income60k,
            taxYear = 2025,
            bracket = HouseholdBracket.ONE_OR_TWO_CHILDREN,
        )
        assertEquals(173_530L, result.thresholdCents)
        assertEquals(26_470L, result.deductibleCents)
        assertEquals(173_530L, result.notDeductibleCents)
        assertEquals(HouseholdBracket.ONE_OR_TWO_CHILDREN, result.bracket)
    }

    @Test
    fun `the explanation names the paragraph and shows the arithmetic in German`() {
        val text = ZumutbareBelastung.apply(
            expensesCents = 200_000L,
            totalIncomeCents = income60k,
            taxYear = 2025,
            bracket = HouseholdBracket.ONE_OR_TWO_CHILDREN,
        ).explanation
        assertTrue(text, text.contains("Zumutbare Belastung 1.735,30 €"))
        assertTrue(text, text.contains("§33 Abs. 3 EStG"))
        assertTrue(text, text.contains("gestaffelt"))
        assertTrue(text, text.contains("2.000,00 €"))
        assertTrue(text, text.contains("264,70 €"))
        assertTrue(text, text.contains("abziehbar"))
    }

    @Test
    fun `expenses below the threshold deduct nothing and the text says so`() {
        val result = ZumutbareBelastung.apply(
            expensesCents = 100_000L,
            totalIncomeCents = income60k,
            taxYear = 2025,
            bracket = HouseholdBracket.ONE_OR_TWO_CHILDREN,
        )
        assertEquals(0L, result.deductibleCents)
        assertEquals(100_000L, result.notDeductibleCents)
        assertTrue(result.explanation, result.explanation.contains("nichts abziehbar"))
        assertTrue(result.explanation, result.explanation.contains("1.000,00 €"))
        assertTrue(result.explanation, result.explanation.contains("§33 Abs. 3 EStG"))
    }

    @Test
    fun `expenses exactly at the threshold deduct nothing`() {
        val result = ZumutbareBelastung.apply(
            expensesCents = 173_530L,
            totalIncomeCents = income60k,
            taxYear = 2025,
            bracket = HouseholdBracket.ONE_OR_TWO_CHILDREN,
        )
        assertEquals(0L, result.deductibleCents)
        assertEquals(173_530L, result.notDeductibleCents)
        assertTrue(result.explanation, result.explanation.contains("nichts abziehbar"))
    }

    @Test
    fun `the two parts always add back up to the expenses`() {
        // The UI shows both halves; a gap or an overlap between them would be a
        // visible inconsistency in the hand-off PDF.
        for (expenses in -50_000L..400_000L step 7_777L) {
            val result = ZumutbareBelastung.apply(
                expensesCents = expenses,
                totalIncomeCents = income60k,
                taxYear = 2025,
                bracket = HouseholdBracket.ONE_OR_TWO_CHILDREN,
            )
            val expected = expenses.coerceAtLeast(0L)
            assertEquals(
                "split does not add up at $expenses",
                expected,
                result.deductibleCents + result.notDeductibleCents,
            )
            assertTrue("negative deduction at $expenses", result.deductibleCents >= 0L)
        }
    }

    // ---------------- bracketFor() ----------------

    @Test
    fun `a negative child count is treated as no children`() {
        assertEquals(
            HouseholdBracket.SINGLE_NO_CHILDREN,
            ZumutbareBelastung.bracketFor(jointAssessment = false, numberOfChildren = -3),
        )
        assertEquals(
            HouseholdBracket.JOINT_NO_CHILDREN,
            ZumutbareBelastung.bracketFor(jointAssessment = true, numberOfChildren = -1),
        )
    }

    @Test
    fun `three or more children land in the lowest bracket`() {
        assertEquals(
            HouseholdBracket.THREE_OR_MORE_CHILDREN,
            ZumutbareBelastung.bracketFor(jointAssessment = false, numberOfChildren = 3),
        )
        assertEquals(
            HouseholdBracket.THREE_OR_MORE_CHILDREN,
            ZumutbareBelastung.bracketFor(jointAssessment = true, numberOfChildren = 12),
        )
        assertEquals(
            HouseholdBracket.THREE_OR_MORE_CHILDREN,
            ZumutbareBelastung.bracketFor(
                jointAssessment = false,
                numberOfChildren = Int.MAX_VALUE,
            ),
        )
    }

    @Test
    fun `joint assessment only changes the bracket when there are no children`() {
        assertEquals(
            HouseholdBracket.SINGLE_NO_CHILDREN,
            ZumutbareBelastung.bracketFor(jointAssessment = false, numberOfChildren = 0),
        )
        assertEquals(
            HouseholdBracket.JOINT_NO_CHILDREN,
            ZumutbareBelastung.bracketFor(jointAssessment = true, numberOfChildren = 0),
        )
        // With children the statute has no separate splitting column, so both
        // assessment types share one bracket.
        for (children in 1..2) {
            assertEquals(
                HouseholdBracket.ONE_OR_TWO_CHILDREN,
                ZumutbareBelastung.bracketFor(
                    jointAssessment = false,
                    numberOfChildren = children,
                ),
            )
            assertEquals(
                HouseholdBracket.ONE_OR_TWO_CHILDREN,
                ZumutbareBelastung.bracketFor(
                    jointAssessment = true,
                    numberOfChildren = children,
                ),
            )
        }
    }

    // ---------------- Table integrity ----------------

    @Test
    fun `every tabulated year reproduces the published figures from one table`() {
        // The §33 Abs. 3 table has not changed since 1975 and is held per year
        // only so a future reform is a one-line edit. If a reform really does
        // change a single year, this test must be updated deliberately — that is
        // the point of it.
        //
        // The per-year figures are asserted against [PUBLISHED_CASES] rather than
        // against the 2025 run of the same code: comparing one year's output to
        // another's would hold just as well if both were computed wrongly, so it
        // would prove nothing but that the two years share a table.
        val reference = TaxYearConstants.forYear(2025).zumutbareBelastung
        for (year in TaxYearConstants.knownYears) {
            assertEquals(
                "zumutbare-Belastung table differs in $year",
                reference,
                TaxYearConstants.forYear(year).zumutbareBelastung,
            )
            for (case in PUBLISHED_CASES) {
                assertEquals(
                    "threshold in $year for ${case.bracket} at ${case.incomeCents}",
                    case.expectedThresholdCents,
                    ZumutbareBelastung.thresholdCents(case.incomeCents, year, case.bracket),
                )
            }
            // Zero income carries no burden in every tabulated year either.
            for (bracket in HouseholdBracket.entries) {
                assertEquals(0L, ZumutbareBelastung.thresholdCents(0L, year, bracket))
            }
        }
    }

    @Test
    fun `an absurd income cannot overflow the step arithmetic into a negative`() {
        // Not a plausible income — but a threshold computed by multiplying the
        // top slice by its rate before dividing overflows Long here and comes out
        // NEGATIVE, and a negative threshold makes `apply` report MORE deduction
        // than there were expenses, plus a formatted amount like "-664,0-70 €".
        // The top-slice rates run from 2 % to 7 %, so the result must land inside
        // that band — one bound catches an overflow, the other a lost slice.
        for (bracket in HouseholdBracket.entries) {
            val threshold = ZumutbareBelastung.thresholdCents(Long.MAX_VALUE, 2025, bracket)
            assertTrue(
                "threshold below 1 % of the income for $bracket: $threshold",
                threshold > Long.MAX_VALUE / 100L,
            )
            assertTrue(
                "threshold above 10 % of the income for $bracket: $threshold",
                threshold < Long.MAX_VALUE / 10L,
            )
        }
        val result = ZumutbareBelastung.apply(
            expensesCents = 200_000L,
            totalIncomeCents = Long.MAX_VALUE,
            taxYear = 2025,
            bracket = HouseholdBracket.SINGLE_NO_CHILDREN,
        )
        assertTrue("negative threshold: ${result.thresholdCents}", result.thresholdCents > 0L)
        assertEquals(0L, result.deductibleCents)
        assertEquals(200_000L, result.notDeductibleCents)
    }

    @Test
    fun `the table has one rate per step for every bracket`() {
        for (year in TaxYearConstants.knownYears) {
            val table = TaxYearConstants.forYear(year).zumutbareBelastung
            assertTrue("no step boundaries in $year", table.stepBoundariesEuro.isNotEmpty())
            table.stepBoundariesEuro.zipWithNext { a, b ->
                assertTrue("boundaries must ascend ($year)", a < b)
            }
            assertTrue(
                "boundaries must be positive ($year)",
                table.stepBoundariesEuro.all { it > 0L },
            )
            for (bracket in HouseholdBracket.entries) {
                val rates = table.ratesBasisPoints[bracket]
                    ?: throw AssertionError("bracket $bracket missing in $year")
                // One rate more than there are boundaries: the last one applies
                // to everything above the final step.
                assertEquals(
                    "rate count for $bracket ($year)",
                    table.stepBoundariesEuro.size + 1,
                    rates.size,
                )
                assertTrue("rates must be positive for $bracket ($year)", rates.all { it > 0 })
                rates.zipWithNext { a, b ->
                    assertTrue("rates must not fall for $bracket ($year)", a <= b)
                }
            }
            // Per step, more children and splitting must never cost more.
            val single = table.ratesBasisPoints.getValue(HouseholdBracket.SINGLE_NO_CHILDREN)
            val joint = table.ratesBasisPoints.getValue(HouseholdBracket.JOINT_NO_CHILDREN)
            val twoKids = table.ratesBasisPoints.getValue(HouseholdBracket.ONE_OR_TWO_CHILDREN)
            val manyKids = table.ratesBasisPoints
                .getValue(HouseholdBracket.THREE_OR_MORE_CHILDREN)
            for (step in single.indices) {
                assertTrue("step $step ordering ($year)", single[step] > joint[step])
                assertTrue("step $step ordering ($year)", joint[step] > twoKids[step])
                assertTrue("step $step ordering ($year)", twoKids[step] > manyKids[step])
            }
        }
    }

    private companion object {

        /**
         * The §33 Abs. 3 EStG table applied by hand: 5/6/7, 4/5/6, 2/3/4 and
         * 1/1/2 percent to the slices up to 15.340 €, from there up to 51.130 €,
         * and beyond. These are the external anchors of this suite — every one is
         * reproducible with a pocket calculator from the statute alone, without
         * running the code under test.
         */
        val PUBLISHED_CASES: List<PublishedCase> = listOf(
            // 60.000 € — 767,00 + 2.147,40 + 620,90 = 3.535,30 €.
            PublishedCase(HouseholdBracket.SINGLE_NO_CHILDREN, 6_000_000L, 353_530L),
            // 613,60 + 1.789,50 + 532,20 = 2.935,30 €.
            PublishedCase(HouseholdBracket.JOINT_NO_CHILDREN, 6_000_000L, 293_530L),
            // 306,80 + 1.073,70 + 354,80 = 1.735,30 €.
            PublishedCase(HouseholdBracket.ONE_OR_TWO_CHILDREN, 6_000_000L, 173_530L),
            // 153,40 + 357,90 + 177,40 = 688,70 €.
            PublishedCase(HouseholdBracket.THREE_OR_MORE_CHILDREN, 6_000_000L, 68_870L),
            // Exactly 15.340 €: the first rate on the whole income, nothing else.
            PublishedCase(HouseholdBracket.SINGLE_NO_CHILDREN, 1_534_000L, 76_700L),
            PublishedCase(HouseholdBracket.THREE_OR_MORE_CHILDREN, 1_534_000L, 15_340L),
            // Exactly 51.130 €: the first two rates, never the third.
            PublishedCase(HouseholdBracket.JOINT_NO_CHILDREN, 5_113_000L, 240_310L),
            PublishedCase(HouseholdBracket.ONE_OR_TWO_CHILDREN, 5_113_000L, 138_050L),
        )
    }
}
