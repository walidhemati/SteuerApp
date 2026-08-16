package de.hemati.steuerapp.tax

import de.hemati.steuerapp.data.db.MaritalStatus
import de.hemati.steuerapp.data.db.ReceiptEntity
import de.hemati.steuerapp.data.db.TaxProfileEntity
import de.hemati.steuerapp.data.db.TaxpayerType
import de.hemati.steuerapp.data.model.DeductionCategory
import de.hemati.steuerapp.data.model.TaxEffect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the arithmetic [RulesEngine.summarize] gained when the app stopped
 * printing raw deduction sums and started answering "what do I actually get
 * back": the Homeoffice-Tagespauschale, the year-dependent treatment of union
 * dues, the §35a labour share, the §33 Abs. 3 zumutbare Belastung, the
 * Pauschbetrag-net `additionalIncomeDeductionCents`, the Euro estimate, and the
 * §6 Abs. 2 GWG warning.
 *
 * Deliberately separate from `RulesEngineTest`, which owns the commute tiers,
 * the §35a caps and the year fallback and must keep passing untouched; this file
 * only ever *adds* coverage and carries its own fixtures.
 *
 * Every expected figure below is either spelled out from the statutory anchors in
 * [TaxRuleTable] / [TaxYearConstants] in a comment, or — for the Euro estimate,
 * whose value depends on the whole §32a polynomial — recomputed from
 * [IncomeTaxCalculator] inside the test, so the engine cannot drift away from the
 * calculator it delegates to without a red test.
 */
class RulesEngineDeductionValueTest {

    /**
     * A profile with every field the new engine arithmetic reads, all optional.
     *
     * Defaults describe the deliberately empty profile: a single employee who has
     * entered nothing beyond the mandatory fields. That is the state in which the
     * app must still work and must NOT invent an estimate, so it is the right
     * baseline for every test that adds exactly one fact.
     */
    private fun profile(
        km: Int? = null,
        days: Int? = null,
        homeOfficeDays: Int? = null,
        unionDues: Long? = null,
        incomeCents: Long? = null,
        married: Boolean = false,
        children: Int = 0,
        bundesland: Bundesland? = null,
        churchTaxLiable: Boolean = false,
    ) = TaxProfileEntity(
        steuerklasse = 1,
        taxpayerType = TaxpayerType.EMPLOYEE.name,
        maritalStatus =
            if (married) MaritalStatus.MARRIED.name else MaritalStatus.SINGLE.name,
        commuteOneWayKm = km,
        commuteDaysPerYear = days,
        annualTaxableIncomeCents = incomeCents,
        bundesland = bundesland?.name,
        churchTaxLiable = churchTaxLiable,
        numberOfChildren = children,
        homeOfficeDaysPerYear = homeOfficeDays,
        unionDuesCents = unionDues,
    )

    /**
     * A deductible receipt of [cents] gross in [category].
     *
     * [vatCents] and [labourCents] are null by default because that is what the
     * OCR/parser produces when it recognises neither — the two states the engine
     * has explicit fallbacks for (gross-based GWG check, gross-based §35a credit).
     */
    private fun receipt(
        cents: Long,
        category: DeductionCategory,
        year: Int = 2025,
        vatCents: Long? = null,
        labourCents: Long? = null,
        deductible: Boolean = true,
    ) = ReceiptEntity(
        imagePathEncrypted = "x",
        date = "$year-01-01",
        vendor = "V",
        grossAmountCents = cents,
        vatAmountCents = vatCents,
        category = category,
        deductible = deductible,
        confidence = null,
        citedParagraph = null,
        reason = null,
        taxYear = year,
        notes = null,
        ocrText = "",
        createdAt = 0L,
        labourCostCents = labourCents,
    )

    /** The §9a EStG Arbeitnehmer-Pauschbetrag, unchanged for 2025 and 2026. */
    private val pauschbetrag = 123_000L

    // ---------------- (a) Homeoffice-Tagespauschale ----------------

    /**
     * 100 qualifying days × 6 €/day = 600 €, the plain uncapped case, and it must
     * be identical for both tabulated years: the Steueränderungsgesetz 2025 raised
     * the Entfernungspauschale but left the Tagespauschale at 6 €/1.260 €.
     */
    @Test
    fun `100 home office days give the full 600 euro Tagespauschale in both years`() {
        assertEquals(
            60_000L,
            RulesEngine.homeOfficeAllowanceCents(profile(homeOfficeDays = 100), 2025),
        )
        assertEquals(
            60_000L,
            RulesEngine.homeOfficeAllowanceCents(profile(homeOfficeDays = 100), 2026),
        )
    }

    /**
     * 250 days × 6 € would be 1.500 €, but §4 Abs. 5 Satz 1 Nr. 6c EStG caps the
     * Tagespauschale at 1.260 € per calendar year (= 210 days). The uncapped 1.500 €
     * is the figure a naive multiplication produces, so it is asserted against
     * explicitly rather than merely "≤ cap".
     */
    @Test
    fun `250 home office days are capped at 1260 euro not 1500 euro in both years`() {
        for (year in intArrayOf(2025, 2026)) {
            val actual = RulesEngine.homeOfficeAllowanceCents(profile(homeOfficeDays = 250), year)
            assertEquals("Tagespauschale $year", 126_000L, actual)
            assertFalse("uncapped 1.500 € leaked through in $year", actual == 150_000L)
        }
    }

    /**
     * Missing, zero and negative day counts all yield 0. A day count is something
     * only the user knows, so the engine must never substitute a guess — and a
     * stored profile can hold nonsense, which must not turn into a negative
     * Werbungskosten item.
     */
    @Test
    fun `missing zero or negative home office days yield zero`() {
        assertEquals(0L, RulesEngine.homeOfficeAllowanceCents(null, 2025))
        assertEquals(0L, RulesEngine.homeOfficeAllowanceCents(profile(), 2025))
        assertEquals(0L, RulesEngine.homeOfficeAllowanceCents(profile(homeOfficeDays = 0), 2025))
        assertEquals(0L, RulesEngine.homeOfficeAllowanceCents(profile(homeOfficeDays = -5), 2025))
    }

    /**
     * The Tagespauschale is a Werbungskosten item without a receipt, so it has to
     * sit INSIDE the comparison against the Pauschbetrag — exactly like the
     * commute. €1.000 of receipts alone lose to the €1.230 Pauschbetrag; the same
     * receipts plus 100 home-office days (600 €) win with €1.600.
     */
    @Test
    fun `home office allowance is inside the Werbungskosten Pauschbetrag comparison`() {
        val receipts = listOf(receipt(100_000L, DeductionCategory.WERBUNGSKOSTEN))

        val withoutHomeOffice = RulesEngine.summarize(receipts, profile(), 2025)
        assertFalse(withoutHomeOffice.worthItemizing)
        assertEquals(pauschbetrag, withoutHomeOffice.totalIncomeDeductionCents)
        assertEquals(0L, withoutHomeOffice.homeOfficeAllowanceCents)

        val withHomeOffice =
            RulesEngine.summarize(receipts, profile(homeOfficeDays = 100), 2025)
        assertTrue(withHomeOffice.worthItemizing)
        assertEquals(60_000L, withHomeOffice.homeOfficeAllowanceCents)
        // €1.000 receipts + €600 Tagespauschale = €1.600 > €1.230.
        assertEquals(160_000L, withHomeOffice.totalIncomeDeductionCents)
        // The rule that produced the figure must be citable in the UI/PDF.
        assertTrue(withHomeOffice.appliedRules.any { it.id == "homeoffice_tagespauschale" })
    }

    // ---------------- (b) Homeoffice + Pendeln together ----------------

    /**
     * Commute and Tagespauschale are cumulative inside the comparison: €600
     * commute (10 km × 200 days × 30 ct, 2025) + €600 receipts = €1.200 still
     * loses to the €1.230 Pauschbetrag, and it is the €180 of home-office days
     * that tips the verdict to €1.380.
     */
    @Test
    fun `commute and home office both count toward the Pauschbetrag comparison`() {
        val receipts = listOf(receipt(60_000L, DeductionCategory.WERBUNGSKOSTEN))

        val commuteOnly = RulesEngine.summarize(receipts, profile(km = 10, days = 200), 2025)
        assertFalse(commuteOnly.worthItemizing)
        assertEquals(pauschbetrag, commuteOnly.totalIncomeDeductionCents)

        val both = RulesEngine.summarize(
            receipts,
            profile(km = 10, days = 200, homeOfficeDays = 30),
            2025,
        )
        assertEquals(60_000L, both.commuteAllowanceCents)
        assertEquals(18_000L, both.homeOfficeAllowanceCents)
        assertTrue(both.worthItemizing)
        // 60.000 + 60.000 + 18.000 = 138.000 ct = €1.380,00
        assertEquals(138_000L, both.totalIncomeDeductionCents)
    }

    /**
     * 200 commuting days + 30 home-office days = exactly 230, the plausible
     * five-day working year, which is still a possible year — the flag must not
     * fire on the boundary, or it would nag a user whose figures are fine.
     */
    @Test
    fun `exactly 230 commute plus home office days is still plausible`() {
        val s = RulesEngine.summarize(
            emptyList(),
            profile(km = 10, days = 200, homeOfficeDays = 30),
            2025,
        )
        assertEquals(230, RulesEngine.PLAUSIBLE_WORK_DAYS)
        assertFalse(s.commuteAndHomeOfficeImplausible)
    }

    /**
     * One day more and the two day counts cannot both be true: §4 Abs. 5 Satz 1
     * Nr. 6c EStG allows the Tagespauschale OR the Entfernungspauschale for a
     * given calendar day, never both, so 231 counted days means the same days were
     * claimed twice somewhere.
     */
    @Test
    fun `231 commute plus home office days flips the implausibility flag`() {
        val s = RulesEngine.summarize(
            emptyList(),
            profile(km = 10, days = 200, homeOfficeDays = 31),
            2025,
        )
        assertTrue(s.commuteAndHomeOfficeImplausible)
    }

    // ---------------- (c) Gewerkschaftsbeiträge, the year-dependent branch ----

    /**
     * 2025: dues are ordinary Werbungskosten and go INTO the comparison. €200 of
     * dues and nothing else therefore yield the €1.230 Pauschbetrag — NOT
     * €1.430. Getting this wrong invents €200 of deduction out of a rule that
     * only takes effect on 01.01.2026.
     */
    @Test
    fun `2025 union dues stay inside the Pauschbetrag comparison`() {
        val s = RulesEngine.summarize(emptyList(), profile(unionDues = 20_000L), 2025)

        assertEquals(20_000L, s.unionDuesCents)
        assertFalse(s.unionDuesAdditionalToPauschbetrag)
        assertFalse(s.worthItemizing)
        assertEquals(pauschbetrag, s.totalIncomeDeductionCents)
        assertFalse("1.430 € is the 2026 answer", s.totalIncomeDeductionCents == 143_000L)
        // Nothing beyond the automatic Pauschbetrag was gained.
        assertEquals(0L, s.additionalIncomeDeductionCents)
        val note = s.perCategory.getValue(DeductionCategory.WERBUNGSKOSTEN).note
        assertTrue(note.contains("Enthält Gewerkschaftsbeitrag"))
        assertFalse(note.contains("ab 2026 zusätzlich zum Pauschbetrag"))
    }

    /**
     * 2026 (§9 EStG in der Fassung ab 01.01.2026): the same €200 deduct ON TOP of
     * the Pauschbetrag, so the total is €1.230 + €200 = €1.430.
     *
     * [TaxReturnSummary.worthItemizing] must nevertheless stay false: the dues are
     * held out of the comparison, so nothing itemised beat the Pauschbetrag and
     * telling the user "collecting receipts pays off" would be unfounded.
     */
    @Test
    fun `2026 union dues are additional to the Pauschbetrag`() {
        val s = RulesEngine.summarize(emptyList(), profile(unionDues = 20_000L), 2026)

        assertEquals(20_000L, s.unionDuesCents)
        assertTrue(s.unionDuesAdditionalToPauschbetrag)
        assertFalse(s.worthItemizing)
        // 123.000 + 20.000 = 143.000 ct = €1.430,00
        assertEquals(143_000L, s.totalIncomeDeductionCents)
        assertTrue(
            s.perCategory.getValue(DeductionCategory.WERBUNGSKOSTEN)
                .note.contains("ab 2026 zusätzlich zum Pauschbetrag"),
        )
    }

    /**
     * The dues survive the Pauschbetrag subtraction that produces
     * [TaxReturnSummary.additionalIncomeDeductionCents]: because they sit on top
     * of the Pauschbetrag rather than inside it, all €200 are a real gain and must
     * reach the Euro estimate. In 2025 the same input gains nothing (asserted
     * above), which is the whole point of keeping the two branches apart.
     */
    @Test
    fun `2026 union dues survive into the additional income deduction`() {
        val s = RulesEngine.summarize(emptyList(), profile(unionDues = 20_000L), 2026)
        assertEquals(20_000L, s.additionalIncomeDeductionCents)
    }

    /**
     * The Pauschbetrag subtraction that produces
     * [TaxReturnSummary.additionalIncomeDeductionCents] must not eat into the dues
     * when the itemised Werbungskosten win on their own. €1.500 of receipts plus
     * €200 of dues in 2026:
     *   deductible  = max(1.500, 1.230) + 200 = 1.700 €
     *   additional  = 1.700 − 1.230             =   470 €
     * and the same figure decomposed the other way — €270 of receipts above the
     * Pauschbetrag plus the full €200 of dues — is also 470 €. The two readings
     * agree because exactly one Pauschbetrag is subtracted from a total that
     * contains it once, so nothing is lost and nothing counted twice.
     */
    @Test
    fun `winning receipts plus 2026 dues net exactly one Pauschbetrag`() {
        val s = RulesEngine.summarize(
            listOf(receipt(150_000L, DeductionCategory.WERBUNGSKOSTEN, year = 2026)),
            profile(unionDues = 20_000L),
            2026,
        )

        assertTrue(s.worthItemizing)
        assertTrue(s.unionDuesAdditionalToPauschbetrag)
        assertEquals(170_000L, s.totalIncomeDeductionCents)
        assertEquals(47_000L, s.additionalIncomeDeductionCents)
        // The decomposition, spelled out: receipts above the Pauschbetrag + all dues.
        assertEquals(
            (150_000L - pauschbetrag) + 20_000L,
            s.additionalIncomeDeductionCents,
        )
    }

    /**
     * The extra €200 must be citable. The rule carrying the § is added to
     * [TaxReturnSummary.appliedRules] exactly when the additional arithmetic ran —
     * not in 2025, where the dues merely went into the comparison and the rule
     * changed nothing, and not when the profile records no dues at all. Without it
     * the UI and the PDF would print an uncited amount.
     */
    @Test
    fun `the 2026 union dues rule is cited only when it actually applied`() {
        fun ids(taxYear: Int, dues: Long?) =
            RulesEngine.summarize(emptyList(), profile(unionDues = dues), taxYear)
                .appliedRules.map { it.id }

        assertTrue(
            ids(2026, 20_000L).contains(RulesEngine.UNION_DUES_ADDITIONAL_RULE_ID),
        )
        assertFalse(
            ids(2025, 20_000L).contains(RulesEngine.UNION_DUES_ADDITIONAL_RULE_ID),
        )
        assertFalse(ids(2026, null).contains(RulesEngine.UNION_DUES_ADDITIONAL_RULE_ID))
    }

    /**
     * The dues come from the profile, and the same invoice photographed as a receipt
     * is ordinary Werbungskosten (§9 Abs. 1 EStG names Beiträge zu Berufsverbänden)
     * that the engine cannot tell from an Arbeitsmittel — it would be summed into
     * `rawSumCents` AND added again from the profile. Nothing stored makes that
     * detectable, so the note has to warn about it wherever the figure is shown.
     */
    @Test
    fun `the union dues note warns that a captured receipt would double count`() {
        for (year in intArrayOf(2025, 2026)) {
            val s = RulesEngine.summarize(emptyList(), profile(unionDues = 20_000L), year)
            val note = s.perCategory.getValue(DeductionCategory.WERBUNGSKOSTEN).note
            assertTrue("year $year", note.contains("doppelt gezählt"))
        }
    }

    /**
     * A negative stored amount is coerced to 0 instead of shrinking the
     * Pauschbetrag, and it must not switch the 2026 "additional" branch on: a
     * profile can hold nonsense, and a negative Werbungskosten item would be
     * a deduction the statute has no concept of.
     */
    @Test
    fun `negative union dues are coerced to zero and do not trigger the 2026 branch`() {
        val s = RulesEngine.summarize(emptyList(), profile(unionDues = -5_000L), 2026)
        assertEquals(0L, s.unionDuesCents)
        assertFalse(s.unionDuesAdditionalToPauschbetrag)
        assertEquals(pauschbetrag, s.totalIncomeDeductionCents)
    }

    // ---------------- (d) §35a Arbeitskosten ----------------

    /**
     * The defect the `labourCostCents` column exists to fix: a €3.000 craftsman
     * invoice stating €600 of Arbeitskosten yields 20 % × €600 = €120, not
     * 20 % × €3.000 = €600. With the labour figure present the credit is exact,
     * so [TaxReturnSummary.taxCreditsAssumeFullInvoiceIsLabour] must be FALSE.
     */
    @Test
    fun `35a credit uses the stated labour share not the gross invoice`() {
        val s = RulesEngine.summarize(
            listOf(
                receipt(
                    300_000L,
                    DeductionCategory.HANDWERKERLEISTUNGEN,
                    labourCents = 60_000L,
                ),
            ),
            profile(),
            2025,
        )

        assertEquals(12_000L, s.totalTaxCreditCents)
        assertFalse("60.000 ct is the gross-based overstatement", s.totalTaxCreditCents == 60_000L)
        assertFalse(s.taxCreditsAssumeFullInvoiceIsLabour)
        assertEquals(1, s.labourCostReceiptCount)
        val total = s.perCategory.getValue(DeductionCategory.HANDWERKERLEISTUNGEN)
        // The gross is still reported as the raw sum — only the credit narrows.
        assertEquals(300_000L, total.rawSumCents)
        assertTrue(total.note.contains("getrennt ausgewiesenen"))
    }

    /**
     * Same invoice without a stated labour share: the gross stands in, the credit
     * is 20 % × €3.000 = €600 and is an UPPER BOUND — which is precisely what the
     * flag has to announce, because that figure would otherwise go into the ELSTER
     * hand-off PDF as if it were a filing amount.
     */
    @Test
    fun `35a credit falls back to the gross and flags it when no labour share is stated`() {
        val s = RulesEngine.summarize(
            listOf(receipt(300_000L, DeductionCategory.HANDWERKERLEISTUNGEN)),
            profile(),
            2025,
        )

        assertEquals(60_000L, s.totalTaxCreditCents)
        assertTrue(s.taxCreditsAssumeFullInvoiceIsLabour)
        assertEquals(0, s.labourCostReceiptCount)
        assertTrue(
            s.perCategory.getValue(DeductionCategory.HANDWERKERLEISTUNGEN)
                .note.contains("OBERGRENZE"),
        )
    }

    /**
     * Mixing both kinds inside one category is the normal case, which is why the
     * base is summed per receipt: €600 stated labour + €1.000 gross fallback =
     * €1.600 → €320. One receipt lacks the split, so the warning stays TRUE for
     * the whole category and the counter reports only the one exact receipt.
     */
    @Test
    fun `a mixed 35a category keeps the gross warning and counts only the exact receipt`() {
        val s = RulesEngine.summarize(
            listOf(
                receipt(
                    300_000L,
                    DeductionCategory.HANDWERKERLEISTUNGEN,
                    labourCents = 60_000L,
                ),
                receipt(100_000L, DeductionCategory.HANDWERKERLEISTUNGEN),
            ),
            profile(),
            2025,
        )

        // 20 % of (60.000 + 100.000) = 32.000 ct = €320,00
        assertEquals(32_000L, s.totalTaxCreditCents)
        assertTrue(s.taxCreditsAssumeFullInvoiceIsLabour)
        assertEquals(1, s.labourCostReceiptCount)
        assertTrue(
            s.perCategory.getValue(DeductionCategory.HANDWERKERLEISTUNGEN)
                .note.contains("bei 1 von 2 Belegen"),
        )
    }

    /**
     * A labour figure above the gross is a transcription error and is clamped to
     * the gross, so it can never inflate the credit: €5.000 of "labour" on a
     * €1.000 invoice yields 20 % × €1.000 = €200 — the identical figure the gross
     * fallback would give — and never 20 % × €5.000 = €1.000.
     *
     * Because the base used WAS the gross, the receipt must also carry the
     * gross-based upper-bound warning and must NOT be counted as one with a stated
     * labour share. Reporting it as exact was the clamp hiding the data bug it had
     * papered over: the credit was right, but the one red sentence that tells the
     * user to look at that invoice again never appeared.
     */
    @Test
    fun `a labour share above the gross is clamped and warns like a gross figure`() {
        val s = RulesEngine.summarize(
            listOf(
                receipt(
                    100_000L,
                    DeductionCategory.HANDWERKERLEISTUNGEN,
                    labourCents = 500_000L,
                ),
            ),
            profile(),
            2025,
        )

        assertEquals(20_000L, s.totalTaxCreditCents)
        assertFalse("20 % of the bogus 5.000 € leaked through", s.totalTaxCreditCents == 100_000L)
        assertEquals(0, s.labourCostReceiptCount)
        assertTrue(s.taxCreditsAssumeFullInvoiceIsLabour)
        assertTrue(
            s.perCategory.getValue(DeductionCategory.HANDWERKERLEISTUNGEN)
                .note.contains("OBERGRENZE"),
        )
    }

    /**
     * A negative stored labour share is likewise not a labour figure: the base is
     * floored at 0, so the credit is 0 rather than negative, and the receipt raises
     * the same warning. 20 % of a negative base would be a Steuerermäßigung that
     * INCREASES the tax owed, which §35a has no concept of.
     */
    @Test
    fun `a negative labour share yields no credit and never a negative one`() {
        val s = RulesEngine.summarize(
            listOf(
                receipt(
                    100_000L,
                    DeductionCategory.HANDWERKERLEISTUNGEN,
                    labourCents = -60_000L,
                ),
            ),
            profile(),
            2025,
        )

        assertEquals(0L, s.totalTaxCreditCents)
        assertEquals(0, s.labourCostReceiptCount)
        assertTrue(s.taxCreditsAssumeFullInvoiceIsLabour)
    }

    /**
     * A stored gross below zero — a credit note, a corrupted row — must not take the
     * whole summary down. `coerceIn(0, gross)` throws on the empty range this
     * produces, and the receipt Flow that renders the summary has no error branch:
     * the app would die on the return screen with an uncaught exception. The engine
     * has to stay a total function, so the base is floored instead and the credit is
     * 0.
     */
    @Test
    fun `a negative gross amount does not crash the summary and yields no credit`() {
        val s = RulesEngine.summarize(
            listOf(
                receipt(
                    -10_000L,
                    DeductionCategory.HANDWERKERLEISTUNGEN,
                    labourCents = 5_000L,
                ),
            ),
            profile(),
            2025,
        )

        assertEquals(0L, s.totalTaxCreditCents)
        assertEquals(0, s.labourCostReceiptCount)
    }

    /**
     * The §35a Abs. 3 Höchstbetrag still binds when the labour share itself is
     * large: 20 % × €9.000 = €1.800 is cut to the €1.200 annual maximum. The
     * labour column narrows the base, it does not lift the cap.
     */
    @Test
    fun `the 1200 euro Handwerker cap still binds on large labour costs`() {
        val s = RulesEngine.summarize(
            listOf(
                receipt(
                    1_000_000L,
                    DeductionCategory.HANDWERKERLEISTUNGEN,
                    labourCents = 900_000L,
                ),
            ),
            profile(),
            2025,
        )

        assertEquals(120_000L, s.totalTaxCreditCents)
        assertTrue(
            s.perCategory.getValue(DeductionCategory.HANDWERKERLEISTUNGEN)
                .note.contains("Höchstbetrag erreicht"),
        )
    }

    // ---------------- (e) §33 Abs. 3 zumutbare Belastung ----------------

    /**
     * With an income recorded the threshold is applied for real. Single, no
     * children, €20.000 income, stepwise per BFH VI R 75/14:
     *   15.340 € × 5 %                    =   767,00 €
     *   (20.000 − 15.340) = 4.660 € × 6 % =   279,60 €
     *                                     = 1.046,60 €
     * so €2.000 of Krankheitskosten leave €953,40 deductible, and the category's
     * figure must be exactly the one [ZumutbareBelastung] produced — no second,
     * divergent computation inside the engine.
     */
    @Test
    fun `33 expenses are reduced by the stepwise zumutbare Belastung when income is known`() {
        val s = RulesEngine.summarize(
            listOf(receipt(200_000L, DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN)),
            profile(incomeCents = 2_000_000L),
            2025,
        )

        val zb = s.zumutbareBelastung
        assertNotNull(zb)
        assertEquals(104_660L, zb!!.thresholdCents)
        assertEquals(95_340L, zb.deductibleCents)
        assertEquals(HouseholdBracket.SINGLE_NO_CHILDREN, zb.bracket)

        val total = s.perCategory.getValue(DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN)
        assertEquals(200_000L, total.rawSumCents)
        assertEquals(zb.deductibleCents, total.deductibleCents)
        assertEquals(95_340L, total.deductibleCents)
        assertTrue(total.note.contains("Zumutbare Belastung"))
        // €1.230 Pauschbetrag (no Werbungskosten at all) + €953,40 of §33.
        assertEquals(pauschbetrag + 95_340L, s.totalIncomeDeductionCents)
    }

    /**
     * Without an income the threshold is not computable, so the sum passes through
     * UNREDUCED and the note says so. Subtracting a guessed threshold would
     * understate a sick user's deduction; silently dropping the threshold and
     * calling the result final would overstate it. Passing it through and saying
     * the figure is not final is the only honest third option.
     */
    @Test
    fun `33 expenses pass through unreduced when the profile has no income`() {
        val s = RulesEngine.summarize(
            listOf(receipt(200_000L, DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN)),
            profile(),
            2025,
        )

        assertNull(s.zumutbareBelastung)
        val total = s.perCategory.getValue(DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN)
        assertEquals(200_000L, total.deductibleCents)
        assertTrue(total.note.contains("Ungekürzt summiert"))
        assertTrue(total.note.contains("nicht berechnen"))
        assertEquals(pauschbetrag + 200_000L, s.totalIncomeDeductionCents)
    }

    /**
     * Expenses below the threshold deduct nothing at all. Single, no children,
     * €60.000 income:
     *   15.340 € × 5 %                     =   767,00 €
     *   (51.130 − 15.340) = 35.790 € × 6 % = 2.147,40 €
     *   (60.000 − 51.130) =  8.870 € × 7 % =   620,90 €
     *                                      = 3.535,30 €
     * which swallows €2.000 of Krankheitskosten entirely.
     */
    @Test
    fun `33 expenses below the zumutbare Belastung are not deductible at all`() {
        val s = RulesEngine.summarize(
            listOf(receipt(200_000L, DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN)),
            profile(incomeCents = 6_000_000L),
            2025,
        )

        val zb = s.zumutbareBelastung
        assertNotNull(zb)
        assertEquals(353_530L, zb!!.thresholdCents)
        assertEquals(0L, zb.deductibleCents)
        assertEquals(200_000L, zb.notDeductibleCents)
        val total = s.perCategory.getValue(DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN)
        assertEquals(0L, total.deductibleCents)
        assertTrue(total.note.contains("übersteigen die zumutbare Belastung nicht"))
        // Only the automatic Pauschbetrag remains.
        assertEquals(pauschbetrag, s.totalIncomeDeductionCents)
    }

    /**
     * The threshold's statutory base is the Gesamtbetrag der Einkünfte, and the
     * profile stores a zu versteuerndes Einkommen — it has to, that is what §32a
     * needs. The zvE is the smaller figure (it is the GdE after Sonderausgaben,
     * after these very expenses and after the Freibeträge), so the threshold comes
     * out too LOW and the deductible amount too HIGH. That is the one direction this
     * app must not err in silently, and [ZumutbareBelastung.thresholdCents] says so
     * in capitals, so the note must state which figure went in.
     *
     * For the €20.000 profile above the difference is concrete: at a real GdE of
     * €25.000 the threshold would be 767 € + 6 % × 9.660 € = 1.346,60 € instead of
     * 1.046,60 €, i.e. €300 less deduction than the app reports.
     */
    @Test
    fun `the 33 note states that the threshold was computed from the zvE`() {
        val s = RulesEngine.summarize(
            listOf(receipt(200_000L, DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN)),
            profile(incomeCents = 2_000_000L),
            2025,
        )

        val note = s.perCategory.getValue(DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN).note
        assertTrue(note.contains("zu versteuernde Einkommen"))
        assertTrue(note.contains("Gesamtbetrag der Einkünfte"))
    }

    // ---------------- (f) additionalIncomeDeductionCents ----------------

    /**
     * When the itemised Werbungskosten lose, the Finanzamt grants the €1.230
     * Pauschbetrag anyway — so the app's receipt collecting added exactly nothing
     * and the additional deduction for that category is 0, even though
     * [TaxReturnSummary.totalIncomeDeductionCents] shows €1.230.
     */
    @Test
    fun `losing Werbungskosten contribute nothing to the additional deduction`() {
        val s = RulesEngine.summarize(
            listOf(receipt(20_000L, DeductionCategory.WERBUNGSKOSTEN)),
            profile(),
            2025,
        )

        assertFalse(s.worthItemizing)
        assertEquals(pauschbetrag, s.totalIncomeDeductionCents)
        assertEquals(0L, s.additionalIncomeDeductionCents)
    }

    /**
     * When they win, only the excess over the Pauschbetrag is a gain: the €1.738
     * commute (25 km, 220 days, 2025 tiers) minus €1.230 = €508.
     */
    @Test
    fun `winning Werbungskosten contribute exactly the excess over the Pauschbetrag`() {
        val s = RulesEngine.summarize(emptyList(), profile(km = 25, days = 220), 2025)

        assertTrue(s.worthItemizing)
        assertEquals(173_800L, s.totalIncomeDeductionCents)
        assertEquals(173_800L - pauschbetrag, s.additionalIncomeDeductionCents)
        assertEquals(50_800L, s.additionalIncomeDeductionCents)
    }

    /**
     * All three income-deduction categories at once. Sonderausgaben and §33 have
     * no automatic allowance modelled, so they count in full; only Werbungskosten
     * are netted against the Pauschbetrag:
     *   Werbungskosten €2.000 − €1.230 =   770,00 €
     *   Sonderausgaben €500 in full    =   500,00 €
     *   §33 €2.000 − €1.046,60         =   953,40 €
     *                                  = 2.223,40 €
     */
    @Test
    fun `the additional deduction mixes Werbungskosten Sonderausgaben and 33 correctly`() {
        val s = RulesEngine.summarize(
            listOf(
                receipt(200_000L, DeductionCategory.WERBUNGSKOSTEN),
                receipt(50_000L, DeductionCategory.SONDERAUSGABEN),
                receipt(200_000L, DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN),
            ),
            profile(incomeCents = 2_000_000L),
            2025,
        )

        assertTrue(s.worthItemizing)
        val werbungskosten = s.perCategory.getValue(DeductionCategory.WERBUNGSKOSTEN)
        val sonderausgaben = s.perCategory.getValue(DeductionCategory.SONDERAUSGABEN)
        val belastungen =
            s.perCategory.getValue(DeductionCategory.AUSSERGEWOEHNLICHE_BELASTUNGEN)
        assertEquals(200_000L, werbungskosten.deductibleCents)
        assertEquals(50_000L, sonderausgaben.deductibleCents)
        assertEquals(95_340L, belastungen.deductibleCents)
        // 200.000 + 50.000 + 95.340 = 345.340 ct total deduction …
        assertEquals(345_340L, s.totalIncomeDeductionCents)
        // … of which 222.340 ct are more than the Pauschbetrag would have given.
        assertEquals(222_340L, s.additionalIncomeDeductionCents)
    }

    // ---------------- (g) the Euro estimate ----------------

    /**
     * No income, no estimate. The app must degrade by omitting the figure, never
     * by inventing a marginal rate — three nulls the UI has to render as "keine
     * Angabe" rather than as €0.
     */
    @Test
    fun `without an income the euro estimate is null rather than zero`() {
        val s = RulesEngine.summarize(
            listOf(receipt(500_000L, DeductionCategory.WERBUNGSKOSTEN, year = 2026)),
            profile(),
            2026,
        )

        assertNull(s.burdenWithoutDeductions)
        assertNull(s.estimatedIncomeTaxSavingCents)
        assertNull(s.estimatedTotalSavingCents)
        // Also null, not 0: without an income the app cannot know whether a §35a
        // credit would find any tax to reduce, and 0 would claim it does.
        assertNull(s.unusableTaxCreditCents)
        // The deduction sums themselves are unaffected — they need no income.
        assertEquals(500_000L, s.totalIncomeDeductionCents)
        assertEquals(377_000L, s.additionalIncomeDeductionCents)
    }

    /**
     * With €60.000 of zvE (2026, single, no church tax) the saving is €678,00 — a
     * figure computed here by hand from §32a Abs. 1 EStG in the Fassung ab VZ 2026,
     * so that the assertion is not merely the implementation restated:
     *
     *   zvE 60.000 €, Zone ab 17.800 €: z = (60.000 − 17.799) / 10.000 = 4,2201
     *     ESt = (173,10 · 4,2201 + 2.397) · 4,2201 + 1.034,87 = 14.233,23 €
     *         → abgerundet auf volle Euro (Satz 6): 14.233 €
     *   Soli: 14.233 € < Freigrenze 20.350 € → 0 €; keine Kirchensteuer
     *   nach 1.770 € Abzug: zvE 58.230 €, z = 4,0431
     *     ESt = (173,10 · 4,0431 + 2.397) · 4,0431 + 1.034,87 = 13.555,79 € → 13.555 €
     *   Ersparnis = 14.233 − 13.555 = 678 €
     *
     * The cross-check against the marginal rate agrees to the euro rounding:
     * 2 · 173,10 · 4,2201 + 2.397 = 3.858 bp, and 1.770 € × 38,58 % = 682,87 €,
     * which the two downward roundings of §32a Abs. 1 Satz 6 turn into 678 €.
     *
     * The equality against [IncomeTaxCalculator] is kept as a second, weaker
     * assertion: it does not pin the amount, but it pins the WIRING — the tax year,
     * the joint flag, the Bundesland and the church-tax flag the engine hands over,
     * and that the engine assesses the tariff twice instead of multiplying by a rate.
     */
    @Test
    fun `the euro saving equals the calculator for the same subject and deduction`() {
        val s = RulesEngine.summarize(
            listOf(receipt(300_000L, DeductionCategory.WERBUNGSKOSTEN, year = 2026)),
            profile(incomeCents = 6_000_000L),
            2026,
        )

        val subject = TaxSubject(
            taxableIncomeCents = 6_000_000L,
            taxYear = 2026,
            jointAssessment = false,
            bundesland = null,
            churchTaxLiable = false,
        )
        // €3.000 itemised − €1.230 Pauschbetrag = €1.770 of real gain.
        assertEquals(177_000L, s.additionalIncomeDeductionCents)
        // The independent figures from the KDoc arithmetic above.
        assertEquals(1_423_300L, s.burdenWithoutDeductions!!.incomeTaxCents)
        assertEquals(0L, s.burdenWithoutDeductions!!.solidaritySurchargeCents)
        assertEquals(67_800L, s.estimatedIncomeTaxSavingCents)
        assertEquals(IncomeTaxCalculator.burden(subject), s.burdenWithoutDeductions)
        assertEquals(
            IncomeTaxCalculator.savingFromDeductionCents(
                subject,
                s.additionalIncomeDeductionCents,
            ),
            s.estimatedIncomeTaxSavingCents,
        )
        assertTrue(s.estimatedIncomeTaxSavingCents!! > 0L)
        // A deduction is worth its marginal-rate fraction, never its face value.
        assertTrue(s.estimatedIncomeTaxSavingCents!! < s.additionalIncomeDeductionCents)
    }

    /**
     * Below the Grundfreibetrag (€12.348 for 2026) the saving is exactly 0, however
     * large the deduction sums are: nobody gets a refund out of tax they never
     * paid. This is the case a marginal-rate multiplication gets spectacularly
     * wrong, and the one the app exists to answer honestly.
     */
    @Test
    fun `an income below the Grundfreibetrag saves exactly zero`() {
        val s = RulesEngine.summarize(
            listOf(receipt(500_000L, DeductionCategory.WERBUNGSKOSTEN, year = 2026)),
            profile(incomeCents = 1_000_000L),
            2026,
        )

        // The deduction is real and large …
        assertEquals(500_000L, s.totalIncomeDeductionCents)
        assertEquals(377_000L, s.additionalIncomeDeductionCents)
        // … and worth nothing, because no tax was owed in the first place.
        assertNotNull(s.burdenWithoutDeductions)
        assertEquals(0L, s.burdenWithoutDeductions!!.totalCents)
        assertEquals(0L, s.estimatedIncomeTaxSavingCents)
        assertEquals(0L, s.estimatedTotalSavingCents)
    }

    /**
     * The boundary itself: an income of EXACTLY the Grundfreibetrag (€12.348 for
     * 2026, read off [TaxYearConstants] rather than typed here) is the last income
     * §32a taxes at zero, so the burden, the marginal rate and the saving are all 0
     * — and 0, not null: the income IS known, and "you get nothing back" is an
     * answer, while null means "cannot say".
     */
    @Test
    fun `an income of exactly the Grundfreibetrag is taxed and saves zero`() {
        val grundfreibetrag = TaxYearConstants.forYear(2026).tariff.grundfreibetragCents
        assertEquals(1_234_800L, grundfreibetrag)

        val s = RulesEngine.summarize(
            listOf(receipt(500_000L, DeductionCategory.WERBUNGSKOSTEN, year = 2026)),
            profile(incomeCents = grundfreibetrag),
            2026,
        )

        assertEquals(377_000L, s.additionalIncomeDeductionCents)
        assertNotNull(s.burdenWithoutDeductions)
        assertEquals(0L, s.burdenWithoutDeductions!!.incomeTaxCents)
        assertEquals(0L, s.burdenWithoutDeductions!!.totalCents)
        assertEquals(0, s.burdenWithoutDeductions!!.marginalRateBasisPoints)
        assertEquals(0L, s.estimatedIncomeTaxSavingCents)
        assertEquals(0L, s.estimatedTotalSavingCents)
    }

    /**
     * §35a ermäßigt die tarifliche Einkommensteuer and can never push it below zero:
     * an Ermäßigung with no tax to reduce is neither refunded nor carried forward.
     * A user at €10.000 of zvE (2026: below the €12.348 Grundfreibetrag) with a
     * €1.000 Handwerker invoice therefore gets back nothing at all — the estimate
     * must be €0, not the €200 that 20 % of the invoice suggests.
     *
     * [TaxReturnSummary.totalTaxCreditCents] itself stays at the full €200: that is
     * the figure the Anlage asks for, and the Finanzamt applies the ceiling itself.
     * Only the euro estimate narrows it, and the note has to say that it did.
     */
    @Test
    fun `a 35a credit is worth nothing to a taxpayer below the Grundfreibetrag`() {
        val s = RulesEngine.summarize(
            listOf(receipt(100_000L, DeductionCategory.HANDWERKERLEISTUNGEN, year = 2026)),
            profile(incomeCents = 1_000_000L),
            2026,
        )

        assertEquals(20_000L, s.totalTaxCreditCents)
        assertEquals(0L, s.estimatedIncomeTaxSavingCents)
        assertEquals(20_000L, s.unusableTaxCreditCents)
        assertEquals(0L, s.estimatedTotalSavingCents)
        assertFalse(
            "20 % of the invoice was promised anyway",
            s.estimatedTotalSavingCents == 20_000L,
        )
        assertTrue(
            s.perCategory.getValue(DeductionCategory.HANDWERKERLEISTUNGEN)
                .note.contains("ohne Wirkung"),
        )
    }

    /**
     * [TaxReturnSummary.estimatedTotalSavingCents] is the ONE legitimate sum in the
     * summary: both limbs are already euros of tax, the §35a credit reducing the
     * tax owed one-for-one and the income-tax saving having been run through the
     * tariff. It exists so the UI never performs this addition itself and gets the
     * units wrong.
     */
    @Test
    fun `the total saving is the income tax saving plus the 35a credits`() {
        val s = RulesEngine.summarize(
            listOf(
                receipt(300_000L, DeductionCategory.WERBUNGSKOSTEN, year = 2026),
                receipt(100_000L, DeductionCategory.HANDWERKERLEISTUNGEN, year = 2026),
            ),
            profile(incomeCents = 6_000_000L),
            2026,
        )

        // 20 % of €1.000, well under the €1.200 cap.
        assertEquals(20_000L, s.totalTaxCreditCents)
        assertNotNull(s.estimatedIncomeTaxSavingCents)
        // At €60.000 of zvE the assessed income tax is €14.233, so the whole credit
        // fits inside it and the §35a ceiling does not bite — the addition is the
        // plain one, and the independent euro figure is €678 + €200 = €878.
        assertEquals(0L, s.unusableTaxCreditCents)
        assertEquals(87_800L, s.estimatedTotalSavingCents)
        assertEquals(
            s.estimatedIncomeTaxSavingCents!! + s.totalTaxCreditCents,
            s.estimatedTotalSavingCents,
        )
    }

    // ---------------- (h) the first invariant, with more moving parts ------

    /**
     * INVARIANT 1: income deductions and §35a tax credits are different units and
     * are computed separately; neither total may ever contain the other's amount.
     *
     * A single combined figure was a real bug in this project — it overstated the
     * benefit and shipped into the ELSTER hand-off PDF. This summary has both
     * kinds at once (€3.000 Werbungskosten; €1.000 Handwerker + €2.000
     * haushaltsnah → €200 + €400 credit), so the two totals are re-derived from
     * `perCategory` by [TaxEffect] and the forbidden sum of €3.600 is asserted
     * against by name.
     */
    @Test
    fun `invariant one income deductions and tax credits are never merged`() {
        val s = RulesEngine.summarize(
            listOf(
                receipt(300_000L, DeductionCategory.WERBUNGSKOSTEN, year = 2026),
                receipt(100_000L, DeductionCategory.HANDWERKERLEISTUNGEN, year = 2026),
                receipt(200_000L, DeductionCategory.HAUSHALTSNAHE_DIENSTLEISTUNGEN, year = 2026),
            ),
            profile(incomeCents = 6_000_000L),
            2026,
        )

        assertEquals(300_000L, s.totalIncomeDeductionCents)
        assertEquals(60_000L, s.totalTaxCreditCents)

        // Each total is exactly its own effect's categories and nothing else.
        assertEquals(
            s.perCategory.values
                .filter { it.effect == TaxEffect.INCOME_DEDUCTION }
                .sumOf { it.deductibleCents },
            s.totalIncomeDeductionCents,
        )
        assertEquals(
            s.perCategory.values
                .filter { it.effect == TaxEffect.TAX_CREDIT }
                .sumOf { it.deductibleCents },
            s.totalTaxCreditCents,
        )

        // The figure that must never appear anywhere: the two units added up.
        val forbiddenCombined = s.totalIncomeDeductionCents + s.totalTaxCreditCents
        assertEquals(360_000L, forbiddenCombined)
        assertFalse(s.totalIncomeDeductionCents == forbiddenCombined)
        assertFalse(s.totalTaxCreditCents == forbiddenCombined)
        assertFalse(s.additionalIncomeDeductionCents == forbiddenCombined)
        // estimatedTotalSaving adds two EURO figures and is therefore legitimate,
        // but it must not coincide with the raw combined sum either.
        assertFalse(s.estimatedTotalSavingCents == forbiddenCombined)
        assertTrue(s.estimatedTotalSavingCents!! < forbiddenCombined)
    }

    // ---------------- (i) §6 Abs. 2 EStG geringwertige Wirtschaftsgüter -----

    /**
     * A €1.500 net desk (€1.785 gross, €285 VAT) is above the €800 net limit of
     * §6 Abs. 2 EStG and in principle has to be depreciated over its useful life
     * (§7 EStG) instead of deducted in full — so the user must be asked, however
     * honestly the receipt was captured.
     */
    @Test
    fun `a work asset above the 800 euro net GWG limit is counted`() {
        val s = RulesEngine.summarize(
            listOf(
                receipt(
                    178_500L,
                    DeductionCategory.WERBUNGSKOSTEN,
                    vatCents = 28_500L,
                ),
            ),
            profile(),
            2025,
        )

        assertEquals(80_000L, TaxYearConstants.forYear(2025).gwgNetLimitCents)
        assertEquals(1, s.gwgOverLimitCount)
    }

    /**
     * A €700 net item (€833 gross, €133 VAT) is under the limit and must not be
     * flagged: the comparison is on the NET amount, so the €833 gross must not
     * trip a warning by itself.
     */
    @Test
    fun `a work asset below the 800 euro net GWG limit is not counted`() {
        val s = RulesEngine.summarize(
            listOf(
                receipt(
                    83_300L,
                    DeductionCategory.WERBUNGSKOSTEN,
                    vatCents = 13_300L,
                ),
            ),
            profile(),
            2025,
        )

        assertEquals(0, s.gwgOverLimitCount)
    }

    /**
     * When the OCR recognised no VAT the engine has no net amount and compares the
     * GROSS against the limit. A €900 gross receipt is therefore flagged even
     * though its real net (≈ €756 at 19 %) is under the limit.
     *
     * That is the documented, deliberate direction of the error: an unnecessary
     * "please check" costs the user a glance, while a silently overstated
     * deduction goes into the PDF they hand to the Finanzamt. The behaviour is
     * asserted as it stands rather than worked around.
     */
    @Test
    fun `a receipt without recognised VAT is compared on its gross amount`() {
        val flagged = RulesEngine.summarize(
            listOf(receipt(90_000L, DeductionCategory.WERBUNGSKOSTEN, vatCents = null)),
            profile(),
            2025,
        )
        assertEquals(1, flagged.gwgOverLimitCount)

        // Below the limit even on the gross → no warning, so the fallback only
        // ever over-warns near the boundary and never fires wholesale.
        val clean = RulesEngine.summarize(
            listOf(receipt(70_000L, DeductionCategory.WERBUNGSKOSTEN, vatCents = null)),
            profile(),
            2025,
        )
        assertEquals(0, clean.gwgOverLimitCount)
    }

    /**
     * The GWG check is a Werbungskosten concept: §6 Abs. 2 EStG is about the
     * acquisition cost of a work asset, not about a §35a service invoice, so a
     * €5.000 craftsman bill must not be counted as an over-limit asset.
     */
    @Test
    fun `the GWG check ignores 35a receipts`() {
        val s = RulesEngine.summarize(
            listOf(receipt(500_000L, DeductionCategory.HANDWERKERLEISTUNGEN)),
            profile(),
            2025,
        )

        assertEquals(0, s.gwgOverLimitCount)
    }
}
