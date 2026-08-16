package de.hemati.steuerapp.tax

import de.hemati.steuerapp.data.db.ReceiptEntity
import de.hemati.steuerapp.data.db.TaxProfileEntity
import de.hemati.steuerapp.data.db.TaxpayerType
import de.hemati.steuerapp.data.db.MaritalStatus
import de.hemati.steuerapp.data.model.DeductionCategory
import de.hemati.steuerapp.data.model.TaxEffect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for the money math in [RulesEngine] and the rate table in
 * [TaxRuleTable]. These guard the two properties that matter most:
 *  - income deductions and §35a tax credits are never mixed into one figure;
 *  - the Entfernungspauschale uses the correct per-year tiered rates.
 */
class RulesEngineTest {

    private fun profile(
        km: Int? = null,
        days: Int? = null,
    ) = TaxProfileEntity(
        steuerklasse = 1,
        taxpayerType = TaxpayerType.EMPLOYEE.name,
        maritalStatus = MaritalStatus.SINGLE.name,
        commuteOneWayKm = km,
        commuteDaysPerYear = days,
    )

    private fun receipt(
        cents: Long,
        category: DeductionCategory,
        year: Int = 2025,
        deductible: Boolean = true,
    ) = ReceiptEntity(
        imagePathEncrypted = "x",
        date = "$year-01-01",
        vendor = "V",
        grossAmountCents = cents,
        vatAmountCents = null,
        category = category,
        deductible = deductible,
        confidence = null,
        citedParagraph = null,
        reason = null,
        taxYear = year,
        notes = null,
        ocrText = "",
        createdAt = 0L,
    )

    // ---------------- Entfernungspauschale ----------------

    @Test
    fun `2025 commute uses 30ct for first 20km and 38ct beyond`() {
        // 20 km × 30 ct = 600 ct; 5 km × 38 ct = 190 ct → 790 ct/day.
        // 790 × 220 days = 173_800 ct = €1.738,00
        val actual = RulesEngine.commuteAllowanceCents(profile(km = 25, days = 220), 2025)
        assertEquals(173_800L, actual)
    }

    @Test
    fun `2025 commute under 20km stays entirely at 30ct`() {
        // 10 km × 30 ct = 300 ct/day × 200 = 60_000 ct = €600,00
        assertEquals(
            60_000L,
            RulesEngine.commuteAllowanceCents(profile(km = 10, days = 200), 2025),
        )
    }

    @Test
    fun `2026 commute uses 38ct from the first kilometre`() {
        // 25 km × 38 ct = 950 ct/day × 220 = 209_000 ct = €2.090,00
        assertEquals(
            209_000L,
            RulesEngine.commuteAllowanceCents(profile(km = 25, days = 220), 2026),
        )
    }

    @Test
    fun `2026 rate beats 2025 for the same commute`() {
        val p = profile(km = 25, days = 220)
        assertTrue(
            RulesEngine.commuteAllowanceCents(p, 2026) >
                RulesEngine.commuteAllowanceCents(p, 2025),
        )
    }

    @Test
    fun `missing or partial commute data yields zero`() {
        assertEquals(0L, RulesEngine.commuteAllowanceCents(null, 2025))
        assertEquals(0L, RulesEngine.commuteAllowanceCents(profile(km = 25), 2025))
        assertEquals(0L, RulesEngine.commuteAllowanceCents(profile(days = 220), 2025))
        assertEquals(0L, RulesEngine.commuteAllowanceCents(profile(km = 0, days = 220), 2025))
        assertEquals(0L, RulesEngine.commuteAllowanceCents(profile(km = 25, days = 0), 2025))
    }

    // ---------------- Pauschbetrag comparison ----------------

    @Test
    fun `commute alone can beat the Pauschbetrag`() {
        // €1.738 commute > €1.230 Pauschbetrag, with no receipts at all.
        val s = RulesEngine.summarize(emptyList(), profile(km = 25, days = 220), 2025)
        assertTrue(s.worthItemizing)
        assertEquals(173_800L, s.totalIncomeDeductionCents)
    }

    @Test
    fun `without commute data small receipts lose to the Pauschbetrag`() {
        val s = RulesEngine.summarize(
            listOf(receipt(20_000L, DeductionCategory.WERBUNGSKOSTEN)),
            profile(),
            2025,
        )
        assertFalse(s.worthItemizing)
        // Pauschbetrag €1.230 wins over the €200 of receipts.
        assertEquals(123_000L, s.totalIncomeDeductionCents)
        assertEquals(0L, s.commuteAllowanceCents)
    }

    @Test
    fun `commute is added to itemised receipts not compared against them`() {
        // €1.000 receipts + €600 commute = €1.600 > €1.230 Pauschbetrag,
        // even though neither one alone would win.
        val s = RulesEngine.summarize(
            listOf(receipt(100_000L, DeductionCategory.WERBUNGSKOSTEN)),
            profile(km = 10, days = 200),
            2025,
        )
        assertTrue(s.worthItemizing)
        assertEquals(160_000L, s.totalIncomeDeductionCents)
    }

    // ---------------- The two totals must never merge ----------------

    @Test
    fun `35a credits are not added into the income deduction total`() {
        val s = RulesEngine.summarize(
            listOf(
                receipt(100_000L, DeductionCategory.WERBUNGSKOSTEN),
                receipt(100_000L, DeductionCategory.HANDWERKERLEISTUNGEN),
            ),
            profile(),
            2025,
        )
        // Werbungskosten €1.000 loses to the €1.230 Pauschbetrag → 123_000.
        assertEquals(123_000L, s.totalIncomeDeductionCents)
        // §35a: 20 % of €1.000 = €200, well under the €1.200 cap.
        assertEquals(20_000L, s.totalTaxCreditCents)
    }

    @Test
    fun `35a credit is capped at the statutory maximum`() {
        // 20 % of €10.000 = €2.000, capped to €1.200 for Handwerkerleistungen.
        val s = RulesEngine.summarize(
            listOf(receipt(1_000_000L, DeductionCategory.HANDWERKERLEISTUNGEN)),
            profile(),
            2025,
        )
        assertEquals(120_000L, s.totalTaxCreditCents)
    }

    @Test
    fun `35a categories are flagged as computed from gross invoices`() {
        val s = RulesEngine.summarize(
            listOf(receipt(50_000L, DeductionCategory.HANDWERKERLEISTUNGEN)),
            profile(),
            2025,
        )
        assertTrue(s.taxCreditsAssumeFullInvoiceIsLabour)
    }

    @Test
    fun `categories carry the correct tax effect`() {
        assertEquals(
            TaxEffect.INCOME_DEDUCTION,
            DeductionCategory.WERBUNGSKOSTEN.effect,
        )
        assertEquals(
            TaxEffect.TAX_CREDIT,
            DeductionCategory.HANDWERKERLEISTUNGEN.effect,
        )
        assertEquals(
            TaxEffect.TAX_CREDIT,
            DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN.effect,
        )
    }

    // ---------------- Year handling ----------------

    @Test
    fun `tabulated years are reported as exact`() {
        assertTrue(RulesEngine.summarize(emptyList(), profile(), 2025).ruleYearIsExact)
        assertTrue(RulesEngine.summarize(emptyList(), profile(), 2026).ruleYearIsExact)
    }

    @Test
    fun `unknown years fall back and are flagged`() {
        val s = RulesEngine.summarize(emptyList(), profile(), 2019)
        assertFalse(s.ruleYearIsExact)
        assertEquals(2025, s.ruleYearUsed)
    }

    @Test
    fun `future unknown year falls back to the latest tabulated year`() {
        val s = RulesEngine.summarize(emptyList(), profile(), 2030)
        assertFalse(s.ruleYearIsExact)
        assertEquals(2026, s.ruleYearUsed)
    }

    @Test
    fun `non-deductible receipts are excluded`() {
        val s = RulesEngine.summarize(
            listOf(receipt(500_000L, DeductionCategory.WERBUNGSKOSTEN, deductible = false)),
            profile(),
            2025,
        )
        assertFalse(s.worthItemizing)
        assertEquals(123_000L, s.totalIncomeDeductionCents)
    }

    @Test
    fun `receipts from another year are excluded`() {
        val s = RulesEngine.summarize(
            listOf(receipt(500_000L, DeductionCategory.WERBUNGSKOSTEN, year = 2024)),
            profile(),
            2025,
        )
        assertEquals(123_000L, s.totalIncomeDeductionCents)
    }

    // ---------------- Rate table integrity ----------------

    @Test
    fun `every tabulated year has a verified Pauschbetrag and commute rule`() {
        for (year in TaxRuleTable.knownYears) {
            val rules = TaxRuleTable.rulesFor(year)
            val pausch = rules.single { it.isFlatAllowance }
            assertTrue("Pauschbetrag $year unverified", pausch.verified)
            assertTrue("Pauschbetrag $year has no cap", (pausch.capCents ?: 0) > 0)

            val commute = rules.single { it.kmRates != null }
            assertTrue("commute $year unverified", commute.verified)
            assertTrue("commute $year has no tiers", commute.kmRates!!.isNotEmpty())
        }
    }

    @Test
    fun `km tiers are contiguous and ordered with an open final tier`() {
        for (year in TaxRuleTable.knownYears) {
            val tiers = TaxRuleTable.rulesFor(year).single { it.kmRates != null }.kmRates!!
            assertEquals("first tier must start at km 1 ($year)", 1, tiers.first().fromKm)
            assertEquals("final tier must be unbounded ($year)", null, tiers.last().toKm)
            tiers.zipWithNext { a, b ->
                assertEquals(
                    "tiers must be contiguous ($year)",
                    (a.toKm ?: error("only the last tier may be open")) + 1,
                    b.fromKm,
                )
            }
        }
    }
}
