package de.hemati.steuerapp.tax

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [DocumentChecklist] and [MandatoryFilingCheck].
 *
 * The checklist is static data, so the tests pin the two things static data gets
 * wrong: an item that quietly claims to be retrievable via VaSt (sending the user
 * to Mein ELSTER for a document that is not there) or to be collected by this app
 * (sending them nowhere at all), and a filter that hides an item the user needs.
 *
 * For [MandatoryFilingCheck] the tests pin both sides of every threshold. "Über
 * 410 €" and "über dem Grundfreibetrag" are strict comparisons, and the year the
 * Grundfreibetrag is read for has to be the year asked about — a 2026 pensioner
 * judged against the 2025 figure would be told to file when they need not.
 */
class DocumentChecklistTest {

    // ---------------- Structural integrity of the checklist ----------------

    @Test
    fun `every section has a non-blank title and at least one item`() {
        assertTrue(DocumentChecklist.sections.isNotEmpty())
        for (section in DocumentChecklist.sections) {
            assertTrue("blank section title", section.title.isNotBlank())
            assertTrue("empty section: ${section.title}", section.items.isNotEmpty())
        }
    }

    @Test
    fun `no item label is blank and no source note is blank when present`() {
        for (item in allItems()) {
            assertTrue("blank label", item.label.isNotBlank())
            item.sourceNote?.let {
                assertTrue("blank source note for '${item.label}'", it.isNotBlank())
            }
        }
    }

    @Test
    fun `every item names at least one taxpayer situation`() {
        for (item in allItems()) {
            assertTrue("no situation for '${item.label}'", item.relevantFor.isNotEmpty())
        }
    }

    @Test
    fun `the eight Berater sections are present in order`() {
        assertEquals(
            listOf(
                "Stammdaten",
                "Einnahmen",
                "Werbungskosten",
                "Sonderausgaben",
                "Außergewöhnliche Belastungen",
                "Haushaltsnahe Dienstleistungen und Handwerkerleistungen",
                "Kapitalerträge",
                "Vermietung und Verpachtung",
            ),
            DocumentChecklist.sections.map { it.title },
        )
    }

    // ---------------- VaSt / Belegabruf ----------------

    @Test
    fun `the VaSt items are exactly the five kinds the Finanzverwaltung holds`() {
        // Lohnsteuerbescheinigung, Renten, Lohnersatzleistungen,
        // Vorsorgeaufwendungen and — only partly — Spenden. Nothing else may be
        // flagged: the user would look for it in Mein ELSTER and not find it.
        val expected = listOf(
            "Lohnsteuerbescheinigung",
            "Rentenbezugsmitteilungen",
            "Lohnersatzleistungen",
            "Vorsorgeaufwendungen",
            "Spenden",
        )
        assertEquals(expected.size, DocumentChecklist.vastItems.size)
        for (keyword in expected) {
            assertEquals(
                "expected exactly one VaSt item for '$keyword'",
                1,
                DocumentChecklist.vastItems.count { it.label.contains(keyword) },
            )
        }
    }

    @Test
    fun `Lohnsteuerbescheinigung is retrievable via VaSt`() {
        val item = allItems().single { it.label.startsWith("Lohnsteuerbescheinigung") }
        assertTrue(item.availableViaVaSt)
        assertFalse("VaSt documents are not collected by this app", item.collectedByThisApp)
    }

    @Test
    fun `the Spenden item warns that VaSt covers them only partly`() {
        val item = DocumentChecklist.vastItems.single { it.label.contains("Spenden") }
        assertTrue(item.sourceNote!!.contains("TEILS"))
    }

    @Test
    fun `Kapitalertraege and Vermietung documents are never flagged as electronic`() {
        // The banks report Kapitalerträge to the Finanzamt, but the
        // Steuerbescheinigung is not part of the Belegabruf catalogue, and nothing
        // about a let flat is. Flagging either would be an invented convenience.
        val sections = DocumentChecklist.sections
            .filter { it.title == "Kapitalerträge" || it.title == "Vermietung und Verpachtung" }
        assertEquals(2, sections.size)
        for (item in sections.flatMap { it.items }) {
            assertFalse("'${item.label}' must not claim VaSt", item.availableViaVaSt)
        }
    }

    // ---------------- What this app does and does not collect ----------------

    @Test
    fun `only Werbungskosten and 35a items are marked as collected by this app`() {
        val allowed = setOf(
            "Werbungskosten",
            "Haushaltsnahe Dienstleistungen und Handwerkerleistungen",
        )
        for (section in DocumentChecklist.sections) {
            if (section.title in allowed) continue
            for (item in section.items) {
                assertFalse(
                    "'${item.label}' in ${section.title} must not claim app coverage",
                    item.collectedByThisApp,
                )
            }
        }
    }

    @Test
    fun `the 35a payment proof warning is part of the checklist`() {
        assertTrue(allItems().contains(DocumentChecklist.paymentProofWarning))
    }

    @Test
    fun `the payment proof warning demands an invoice and a non-cash payment`() {
        val warning = DocumentChecklist.paymentProofWarning
        assertTrue(warning.label.contains("Zahlungsnachweis"))
        assertTrue(warning.label.contains("Barzahlung wird nicht anerkannt"))
        val note = warning.sourceNote!!
        assertTrue(note.contains("§35a Abs. 5"))
        assertTrue(note.contains("Rechnung"))
        // The app can see the invoice but never the bank statement.
        assertFalse(warning.collectedByThisApp)
    }

    // ---------------- Filtering by situation ----------------

    @Test
    fun `filtering by EMPLOYEE keeps everyone items and drops landlord-only items`() {
        val filtered = DocumentChecklist.forSituations(setOf(TaxpayerSituation.EMPLOYEE))
        val titles = filtered.map { it.title }
        assertTrue("Stammdaten are relevant for everyone", titles.contains("Stammdaten"))
        assertTrue(titles.contains("Werbungskosten"))
        assertFalse(
            "an employee must not be asked for Mietverträge",
            titles.contains("Vermietung und Verpachtung"),
        )
        assertFalse(titles.contains("Kapitalerträge"))
        // The Rentenbezugsmitteilung is pensioner-only and must be gone, while the
        // Lohnsteuerbescheinigung stays.
        val labels = filtered.flatMap { it.items }.map { it.label }
        assertTrue(labels.any { it.startsWith("Lohnsteuerbescheinigung") })
        assertFalse(labels.any { it.startsWith("Rentenbezugsmitteilungen") })
    }

    @Test
    fun `filtering by LANDLORD keeps the Vermietung section and the general ones`() {
        val filtered = DocumentChecklist.forSituations(setOf(TaxpayerSituation.LANDLORD))
        val titles = filtered.map { it.title }
        assertTrue(titles.contains("Vermietung und Verpachtung"))
        assertTrue(titles.contains("Sonderausgaben"))
        assertFalse(titles.contains("Werbungskosten"))
    }

    @Test
    fun `combining situations unions the items rather than intersecting them`() {
        val both = DocumentChecklist.forSituations(
            setOf(TaxpayerSituation.EMPLOYEE, TaxpayerSituation.LANDLORD),
        )
        val titles = both.map { it.title }
        assertTrue(titles.contains("Werbungskosten"))
        assertTrue(titles.contains("Vermietung und Verpachtung"))
    }

    @Test
    fun `filtering never returns an empty section list`() {
        for (situation in TaxpayerSituation.entries) {
            val filtered = DocumentChecklist.forSituations(setOf(situation))
            assertTrue("empty result for $situation", filtered.isNotEmpty())
            assertTrue(filtered.all { it.items.isNotEmpty() })
        }
        // An unknown user (no situation determined yet) still gets the everyone items.
        assertTrue(DocumentChecklist.forSituations(emptySet()).isNotEmpty())
    }

    @Test
    fun `EVERYONE as a filter returns the complete checklist`() {
        val filtered = DocumentChecklist.forSituations(setOf(TaxpayerSituation.EVERYONE))
        assertEquals(DocumentChecklist.sections, filtered)
    }

    // ---------------- Pflichtveranlagung: the no-obligation case ----------------

    @Test
    fun `an all-false input is not mandatory and offers the Antragsveranlagung`() {
        val result = MandatoryFilingCheck.evaluate(FilingObligationInput(), 2025)
        assertFalse(result.mandatory)
        assertTrue(result.reasons.isEmpty())
        val note = result.voluntaryNote
        assertNotNull("voluntary note missing", note)
        assertTrue("four-year deadline missing", note!!.contains("31.12.2029"))
        assertTrue("Destatis average missing", note.contains("1.240"))
    }

    @Test
    fun `the voluntary deadline tracks the tax year`() {
        val note = MandatoryFilingCheck.evaluate(FilingObligationInput(), 2026).voluntaryNote!!
        assertTrue(note.contains("31.12.2030"))
    }

    // ---------------- Pflichtveranlagung: one test per trigger ----------------

    @Test
    fun `each single trigger alone makes the return mandatory with exactly one reason`() {
        val cases = listOf(
            "Gewinneinkünfte" to FilingObligationInput(hasProfitIncome = true),
            "mehrere Arbeitgeber" to
                FilingObligationInput(multipleEmployersSimultaneously = true),
            "Steuerklasse III/V oder IV mit Faktor" to
                FilingObligationInput(taxClassCombinationIiiVOrIvWithFactor = true),
            "Lohnersatzleistungen über 410 €" to
                FilingObligationInput(wageReplacementBenefitsCents = 50_000L),
            "Freibetrag in den ELStAM" to
                FilingObligationInput(individualAllowanceInElstam = true),
            "Vermietungseinkünfte" to FilingObligationInput(hasRentalIncome = true),
            "Rentner über dem Grundfreibetrag" to FilingObligationInput(
                isPensioner = true,
                pensionerIncomeCents = 2_000_000L,
            ),
        )
        for ((label, input) in cases) {
            val result = MandatoryFilingCheck.evaluate(input, 2025)
            assertTrue("$label must be mandatory", result.mandatory)
            assertEquals("$label must yield exactly one reason", 1, result.reasons.size)
            assertNull("$label must not carry a voluntary note", result.voluntaryNote)
        }
    }

    @Test
    fun `several triggers accumulate their reasons`() {
        val result = MandatoryFilingCheck.evaluate(
            FilingObligationInput(
                hasProfitIncome = true,
                multipleEmployersSimultaneously = true,
                taxClassCombinationIiiVOrIvWithFactor = true,
                wageReplacementBenefitsCents = 100_000L,
                individualAllowanceInElstam = true,
                hasRentalIncome = true,
                isPensioner = true,
                pensionerIncomeCents = 3_000_000L,
            ),
            2025,
        )
        assertTrue(result.mandatory)
        assertEquals(7, result.reasons.size)
    }

    @Test
    fun `every reason is a non-empty German sentence citing its ground`() {
        val result = MandatoryFilingCheck.evaluate(
            FilingObligationInput(
                hasProfitIncome = true,
                multipleEmployersSimultaneously = true,
                taxClassCombinationIiiVOrIvWithFactor = true,
                wageReplacementBenefitsCents = 100_000L,
                individualAllowanceInElstam = true,
                hasRentalIncome = true,
                isPensioner = true,
                pensionerIncomeCents = 3_000_000L,
            ),
            2025,
        )
        for (reason in result.reasons) {
            assertTrue("blank reason", reason.isNotBlank())
            assertTrue("reason without justification: $reason", reason.length > 40)
            assertTrue("reason without a § citation: $reason", reason.contains("§"))
            assertTrue("reason is not a sentence: $reason", reason.trimEnd().endsWith("."))
        }
    }

    // ---------------- The 410 € threshold, both sides ----------------

    @Test
    fun `Lohnersatzleistungen of exactly 410 euro are not yet mandatory`() {
        // The statute says "über 410 €", so the boundary value itself does not
        // trigger the obligation.
        val result = MandatoryFilingCheck.evaluate(
            FilingObligationInput(wageReplacementBenefitsCents = 41_000L),
            2025,
        )
        assertFalse(result.mandatory)
        assertNotNull(result.voluntaryNote)
    }

    @Test
    fun `Lohnersatzleistungen of 411 euro are mandatory`() {
        val result = MandatoryFilingCheck.evaluate(
            FilingObligationInput(wageReplacementBenefitsCents = 41_100L),
            2025,
        )
        assertTrue(result.mandatory)
        assertEquals(1, result.reasons.size)
        assertTrue(result.reasons.single().contains("410"))
    }

    @Test
    fun `one cent above the threshold already triggers the obligation`() {
        val result = MandatoryFilingCheck.evaluate(
            FilingObligationInput(
                wageReplacementBenefitsCents =
                    MandatoryFilingCheck.WAGE_REPLACEMENT_THRESHOLD_CENTS + 1L,
            ),
            2025,
        )
        assertTrue(result.mandatory)
    }

    // ---------------- The Grundfreibetrag threshold, per year ----------------

    @Test
    fun `the Grundfreibetrag the pensioner test uses is the published figure`() {
        // The anchor for the two boundary tests below, which need a threshold to sit
        // on and would otherwise fetch it from the very constant they guard. Such a
        // test passes even when the figure is off by a factor of 100 — the one
        // mistake a cent-denominated euro amount really makes.
        for ((year, published) in PUBLISHED_GRUNDFREIBETRAG_CENTS) {
            assertEquals(
                "Grundfreibetrag $year",
                published,
                TaxYearConstants.forYear(year).tariff.grundfreibetragCents,
            )
        }
    }

    @Test
    fun `a pensioner at exactly the published Grundfreibetrag is not mandatory`() {
        for ((year, gfb) in PUBLISHED_GRUNDFREIBETRAG_CENTS) {
            val result = MandatoryFilingCheck.evaluate(
                FilingObligationInput(isPensioner = true, pensionerIncomeCents = gfb),
                year,
            )
            assertFalse("equal to the $year Grundfreibetrag must not trigger", result.mandatory)
        }
    }

    @Test
    fun `a pensioner one cent above the published Grundfreibetrag is mandatory`() {
        for ((year, gfb) in PUBLISHED_GRUNDFREIBETRAG_CENTS) {
            val result = MandatoryFilingCheck.evaluate(
                FilingObligationInput(isPensioner = true, pensionerIncomeCents = gfb + 1L),
                year,
            )
            assertTrue("one cent above the $year Grundfreibetrag must trigger", result.mandatory)
            assertNull(result.voluntaryNote)
        }
    }

    @Test
    fun `the same pension is mandatory in 2025 but not in 2026`() {
        // 12.200 € sits between the 2025 Grundfreibetrag (12.096 €) and the 2026
        // one (12.348 €) — the whole point of reading the figure per year. Both
        // bounds come from the published map, not from the code under test.
        val gfb2025 = PUBLISHED_GRUNDFREIBETRAG_CENTS.getValue(2025)
        val gfb2026 = PUBLISHED_GRUNDFREIBETRAG_CENTS.getValue(2026)
        assertTrue("12.200 € must sit between the two", gfb2025 < 1_220_000L)
        assertTrue("12.200 € must sit between the two", 1_220_000L < gfb2026)

        val input = FilingObligationInput(isPensioner = true, pensionerIncomeCents = 1_220_000L)
        assertTrue(MandatoryFilingCheck.evaluate(input, 2025).mandatory)
        assertFalse(MandatoryFilingCheck.evaluate(input, 2026).mandatory)
    }

    @Test
    fun `the pensioner income is ignored when the pensioner flag is not set`() {
        val result = MandatoryFilingCheck.evaluate(
            FilingObligationInput(isPensioner = false, pensionerIncomeCents = 5_000_000L),
            2025,
        )
        assertFalse(result.mandatory)
    }

    @Test
    fun `a pension reason names the year whose Grundfreibetrag was used`() {
        // 2019 is not tabulated; the fallback year must be stated, not hidden.
        val result = MandatoryFilingCheck.evaluate(
            FilingObligationInput(isPensioner = true, pensionerIncomeCents = 2_000_000L),
            2019,
        )
        val reason = result.reasons.single()
        assertTrue(reason.contains("2019"))
        assertTrue(reason.contains(TaxRuleTable.effectiveYear(2019).toString()))
    }

    // ---------------- The cited norms and the single-home rule ----------------

    @Test
    fun `the pensioner reason cites the Abgabepflicht norm and not only the tariff`() {
        // §32a says tax arises; it obliges nobody to file. The duty is §25 Abs. 3
        // EStG / §56 EStDV, the same pair the Gewinneinkünfte reason cites.
        val reason = MandatoryFilingCheck.evaluate(
            FilingObligationInput(isPensioner = true, pensionerIncomeCents = 2_000_000L),
            2025,
        ).reasons.single()
        assertTrue("Grundfreibetrag norm missing: $reason", reason.contains("§32a"))
        assertTrue("Abgabepflicht norm missing: $reason", reason.contains("§56 EStDV"))
    }

    @Test
    fun `the rental reason names the Grenze the obligation actually depends on`() {
        // hasRentalIncome carries no amount, and §46 Abs. 2 Nr. 1 EStG obliges only
        // above 410 €. The reason must state that instead of claiming an
        // unconditional Pflicht for any rent at all.
        val reason = MandatoryFilingCheck.evaluate(
            FilingObligationInput(hasRentalIncome = true),
            2025,
        ).reasons.single()
        assertTrue("Grenze missing: $reason", reason.contains("410"))
        assertTrue("norm missing: $reason", reason.contains("§46 Abs. 2 Nr. 1"))
    }

    @Test
    fun `the voluntary deadline is not presented as an unconditional 31 December`() {
        // 31.12.2028 is a Sunday, so for tax year 2024 the bare statutory date is
        // wrong on its own — FilingDeadlines shifts it and this sentence must not
        // contradict that.
        val note = MandatoryFilingCheck.evaluate(FilingObligationInput(), 2024).voluntaryNote!!
        assertTrue(note.contains("31.12.2028"))
        assertTrue("§108 Abs. 3 AO caveat missing", note.contains("§108 Abs. 3 AO"))
    }

    @Test
    fun `the checklist takes the 410 euro Grenze from its single source`() {
        val cents = MandatoryFilingCheck.WAGE_REPLACEMENT_THRESHOLD_CENTS
        // The published figure: §46 Abs. 2 Nr. 1 EStG names 410 €, not 41 € and not
        // 4.100 €. Anchored here as a literal so a factor-of-100 slip in the constant
        // fails a test rather than only changing a sentence.
        assertEquals(41_000L, cents)
        // DocumentChecklist prints euros as cents/100, which truncates downwards and
        // would understate the Grenze if it ever stopped being a whole euro amount.
        assertEquals("the Grenze must be a whole euro amount", 0L, cents % 100)
        val item = allItems().single { it.label.startsWith("Bescheinigungen über Lohnersatz") }
        assertTrue(
            "the checklist must name the Grenze from the constant: ${item.sourceNote}",
            item.sourceNote!!.contains("${cents / 100} €"),
        )
    }

    // ---------------- helpers ----------------

    private fun allItems(): List<ChecklistItem> =
        DocumentChecklist.sections.flatMap { it.items }

    private companion object {
        /**
         * The Grundfreibeträge as published, written out rather than read back from
         * [TaxYearConstants]: an external anchor is the only thing that can catch a
         * wrong figure in the constant it is meant to guard.
         *
         * 2025: 12.096 € (§32a EStG i. d. F. des Steuerfortentwicklungsgesetzes).
         * 2026: 12.348 € (§32a EStG in der Fassung ab VZ 2026).
         */
        val PUBLISHED_GRUNDFREIBETRAG_CENTS: Map<Int, Long> = mapOf(
            2025 to 1_209_600L,
            2026 to 1_234_800L,
        )
    }
}
