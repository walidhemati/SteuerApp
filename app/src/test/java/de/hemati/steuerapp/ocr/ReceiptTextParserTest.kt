package de.hemati.steuerapp.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Unit tests for [ReceiptTextParser].
 *
 * The parser only PREFILLS the capture form, so a missing field costs the user a
 * few keystrokes while a wrong field travels silently into the ELSTER hand-off
 * PDF. The tests are therefore weighted towards the cases in which the parser
 * must stay silent — above all the §35a Arbeitskosten line, whose single figure
 * decides whether the Steuerermäßigung is right or several times too high.
 *
 * Everything asserted here is the parser's ACTUAL behaviour. Where that
 * behaviour looks questionable the test says so in a comment rather than
 * asserting the behaviour someone might wish for: the parser is not this file's
 * to change, and a test that lies about today's behaviour hides the gap.
 */
class ReceiptTextParserTest {

    /**
     * Builds a fixture from individual OCR lines.
     *
     * ML Kit returns text line by line, and several parser rules (the two-column
     * Arbeitskosten wrap, vendor selection) depend on the exact line split.
     * Passing lines separately keeps that split visible instead of hiding it in
     * one long embedded string.
     */
    private fun parse(vararg lines: String) =
        ReceiptTextParser.parse(lines.joinToString("\n"))

    // ---------------- §35a Arbeitskosten: the figure is found ----------------

    @Test
    fun `Arbeitskosten line with exactly one amount is extracted`() {
        assertEquals(59_500L, parse("Arbeitskosten 595,00").labourCostCents)
    }

    @Test
    fun `Lohnkosten is recognised as the labour share`() {
        assertEquals(42_000L, parse("Lohnkosten 420,00").labourCostCents)
    }

    @Test
    fun `Arbeitslohn is recognised as the labour share`() {
        assertEquals(31_050L, parse("Arbeitslohn 310,50").labourCostCents)
    }

    @Test
    fun `Lohnanteil is recognised as the labour share`() {
        assertEquals(26_500L, parse("Lohnanteil 265,00").labourCostCents)
    }

    @Test
    fun `Arbeitsanteil is recognised as the labour share`() {
        assertEquals(18_000L, parse("Arbeitsanteil 180,00").labourCostCents)
    }

    @Test
    fun `Montagekosten is recognised as the labour share`() {
        assertEquals(75_000L, parse("Montagekosten 750,00").labourCostCents)
    }

    @Test
    fun `Arbeitsleistung is recognised as the labour share`() {
        // Also covers the grouped-thousands format on a labour line.
        assertEquals(125_000L, parse("Arbeitsleistung 1.250,00").labourCostCents)
    }

    @Test
    fun `Arbeitszeit is recognised as the labour share`() {
        assertEquals(24_000L, parse("Arbeitszeit 240,00").labourCostCents)
    }

    @Test
    fun `labour keyword matches in upper case`() {
        // OCR of a printed invoice header frequently yields all caps.
        assertEquals(59_500L, parse("ARBEITSKOSTEN 595,00").labourCostCents)
    }

    @Test
    fun `labour keyword matches in lower case`() {
        assertEquals(59_500L, parse("arbeitskosten 595,00").labourCostCents)
    }

    @Test
    fun `labour amount wrapped onto the next line is picked up`() {
        // Two-column invoice layouts put the label and the figure into separate
        // OCR lines; the amount is still unambiguous, so it may be used.
        val parsed = parse(
            "Sanitaer Weber GmbH",
            "Arbeitskosten",
            "480,00",
        )
        assertEquals(48_000L, parsed.labourCostCents)
    }

    @Test
    fun `blank line between label and wrapped amount is skipped`() {
        val parsed = parse(
            "Sanitaer Weber GmbH",
            "Arbeitskosten",
            "",
            "480,00",
        )
        assertEquals(48_000L, parsed.labourCostCents)
    }

    // ---------------- §35a Arbeitskosten: ambiguity must yield null ----------

    @Test
    fun `several amounts on the labour line yield null`() {
        // "Arbeitskosten 500,00  19% 95,00  595,00" carries the net labour, the
        // VAT on it and the line total. Nothing in the text says which of the
        // three is which — column order varies per invoice template and OCR
        // does not preserve it. §35a is computed on the GROSS labour, so picking
        // 500,00 would understate the user's credit and picking 95,00 would
        // shrink it to a fifth. null is the correct answer: the engine then
        // falls back to the gross invoice and keeps its "upper bound" warning,
        // and the user can type the figure off the invoice by hand.
        assertNull(parse("Arbeitskosten 500,00 19% 95,00 595,00").labourCostCents)
    }

    @Test
    fun `an ambiguous labour line is skipped and a later clear one still wins`() {
        // 6,00 Std × 65,00 = two amounts on the Arbeitszeit line, so that line
        // is abandoned; the scan continues and finds the unambiguous total.
        val parsed = parse(
            "Arbeitszeit 6,00 Std zu 65,00 EUR/Std",
            "Arbeitskosten 390,00",
        )
        assertEquals(39_000L, parsed.labourCostCents)
    }

    @Test
    fun `receipt without any labour keyword has no labour cost`() {
        val parsed = parse(
            "REWE Markt GmbH",
            "Milch 1,19",
            "SUMME 12,45",
        )
        assertNull(parsed.labourCostCents)
        assertEquals(1_245L, parsed.grossCents)
    }

    @Test
    fun `labour keyword as the last line with no amount yields null`() {
        val parsed = parse(
            "Handwerkerrechnung",
            "Arbeitskosten",
        )
        assertNull(parsed.labourCostCents)
    }

    @Test
    fun `labour keyword followed by a line without an amount yields null`() {
        // The parser only ever looks at ONE following line, and only when that
        // line carries exactly one amount — a cross-reference is not a figure.
        val parsed = parse(
            "Arbeitskosten",
            "siehe Anlage 1",
            "595,00",
        )
        assertNull(parsed.labourCostCents)
    }

    @Test
    fun `Dienstleistung alone is not treated as a labour share`() {
        // The keyword set is deliberately narrow: "Dienstleistung" appears on
        // almost every German invoice, including ones with no labour share at
        // all, and would turn an honest "unknown" into a wrong number.
        val parsed = parse(
            "Gartenpflege Gruen GmbH",
            "Dienstleistung 250,00",
        )
        assertNull(parsed.labourCostCents)
    }

    @Test
    fun `Leistung alone is not treated as a labour share`() {
        val parsed = parse(
            "Malerbetrieb Klein",
            "Leistung gemaess Angebot 250,00",
        )
        assertNull(parsed.labourCostCents)
    }

    @Test
    fun `a compound containing a labour keyword does not match`() {
        // The keywords are word-boundary anchored, so "Arbeitskostenanteil" is
        // not recognised. That is a miss, not a wrong figure — the safe side.
        assertNull(parse("Arbeitskostenanteil 300,00").labourCostCents)
    }

    // ---------------- amount format ----------------

    @Test
    fun `grouped thousands amount is read as cents`() {
        assertEquals(123_456L, parse("SUMME 1.234,56").grossCents)
    }

    @Test
    fun `ungrouped amount is read as cents`() {
        assertEquals(123_456L, parse("SUMME 1234,56").grossCents)
    }

    @Test
    fun `an amount with three decimals is not money`() {
        // Fuel unit prices are printed with three decimals; reading 1,789 as an
        // amount would put a bogus figure into the form.
        val parsed = parse(
            "Tankstelle Nord",
            "Literpreis 1,789",
        )
        assertNull(parsed.grossCents)
    }

    // ---------------- date ----------------

    @Test
    fun `dd MM yyyy date becomes ISO`() {
        assertEquals("2025-03-14", parse("Rechnungsdatum: 14.03.2025").dateIso)
    }

    @Test
    fun `two-digit year is read as 20xx`() {
        assertEquals("2024-01-05", parse("Bon vom 05.01.24").dateIso)
    }

    @Test
    fun `ISO date is taken as is`() {
        assertEquals("2025-07-09", parse("Rechnungsdatum 2025-07-09").dateIso)
    }

    @Test
    fun `an impossible date yields null`() {
        // 32.13.2025 fails the month/day range check. Note that the parser then
        // gives up entirely instead of looking for a later, valid date.
        assertNull(parse("Rechnung vom 32.13.2025", "Lieferung 14.03.2025").dateIso)
    }

    @Test
    fun `day 31 in February is accepted as written`() {
        // Documents ACTUAL behaviour: the check is a range check, not a calendar
        // check, so 31.02. survives as "2025-02-31". Flagged in the report.
        assertEquals("2025-02-31", parse("Datum 31.02.2025").dateIso)
    }

    @Test
    fun `an ISO-looking number anywhere wins over the printed invoice date`() {
        // Documents ACTUAL behaviour: the ISO pattern is tried over the whole
        // text before the German one, so an order number that looks like an ISO
        // date displaces the real date. Flagged in the report.
        val parsed = parse(
            "Auftragsnr. 2025-07-09",
            "Rechnungsdatum: 14.03.2025",
        )
        assertEquals("2025-07-09", parsed.dateIso)
    }

    // ---------------- gross and VAT ----------------

    @Test
    fun `gross comes from the SUMME line and not from the largest line item`() {
        // The largest amount on the receipt is the 1.200,00 item; after the
        // discount the total is 900,00, and that is what must be prefilled.
        val parsed = parse(
            "Baumarkt Nord GmbH",
            "Zement 40 Sack 1.200,00",
            "Rabatt Aktion -300,00",
            "SUMME 900,00",
        )
        assertEquals(90_000L, parsed.grossCents)
    }

    @Test
    fun `without a total keyword the largest amount is used`() {
        val parsed = parse(
            "Baeckerei Mueller",
            "Broetchen 3,50",
            "Kaffee 2,80",
        )
        assertEquals(350L, parsed.grossCents)
    }

    @Test
    fun `VAT is taken from the line naming it`() {
        val parsed = parse(
            "Restaurant Adria",
            "Speisen 84,00",
            "MwSt 19 % 15,96",
            "SUMME 99,96",
        )
        assertEquals(9_996L, parsed.grossCents)
        assertEquals(1_596L, parsed.vatCents)
    }

    // ---------------- vendor ----------------

    @Test
    fun `vendor skips date-only and amount-only lines`() {
        val parsed = parse(
            "14.03.2025",
            "957,95 EUR",
            "Elektro Schmidt GmbH",
        )
        assertEquals("Elektro Schmidt GmbH", parsed.vendor)
    }

    @Test
    fun `vendor skips blank and separator lines and is trimmed`() {
        // Receipt headers are padded and framed; a row without a single letter
        // is never a vendor name.
        val parsed = parse(
            "",
            "==========",
            "   Baeckerei Mueller   ",
        )
        assertEquals("Baeckerei Mueller", parsed.vendor)
    }

    // ---------------- one whole invoice ----------------

    @Test
    fun `realistic craftsman invoice yields all five fields`() {
        // 210,00 material + 595,00 labour = 805,00 net; 19 % = 152,95;
        // total 957,95. Exactly the shape §35a Abs. 3 requires: the labour share
        // stated separately, so the credit can be computed on 595,00 instead of
        // on the whole invoice.
        val parsed = parse(
            "Elektro Schmidt GmbH",
            "Hauptstrasse 12, 50667 Koeln",
            "Rechnung Nr. R-1148",
            "Rechnungsdatum: 14.03.2025",
            "Erneuerung Verteilerkasten",
            "Material 210,00",
            "Arbeitskosten 595,00",
            "Nettobetrag 805,00",
            "zzgl. 19 % MwSt 152,95",
            "SUMME 957,95",
            "Zahlung per Ueberweisung",
        )
        assertEquals("2025-03-14", parsed.dateIso)
        assertEquals("Elektro Schmidt GmbH", parsed.vendor)
        assertEquals(95_795L, parsed.grossCents)
        assertEquals(15_295L, parsed.vatCents)
        assertEquals(59_500L, parsed.labourCostCents)
    }

    @Test
    fun `empty text yields an all-null result`() {
        val parsed = ReceiptTextParser.parse("")
        assertNull(parsed.dateIso)
        assertNull(parsed.vendor)
        assertNull(parsed.grossCents)
        assertNull(parsed.vatCents)
        assertNull(parsed.labourCostCents)
    }

    // ---------------- VAT keywords must not match inside words ---------------
    // The "ust" of Baustelle/Austausch/August used to mark a line as a VAT line,
    // and parseVat takes the LARGEST amount on such a line — so an address or a
    // line item became a four-figure VAT amount. That in turn falsifies the net
    // amount the §6 Abs. 2 EStG GWG check is computed from, which is why these
    // three words get a test each rather than a shared one.

    @Test
    fun `Baustelle in an address line is not read as a VAT line`() {
        val parsed = parse(
            "Dachdecker Weber",
            "Baustelle Hauptstr. 5",
            "Dachreparatur 1.200,00",
            "SUMME 1.200,00",
        )
        assertEquals(120_000L, parsed.grossCents)
        assertNull(parsed.vatCents)
    }

    @Test
    fun `Austausch in a line item is not read as a VAT line`() {
        val parsed = parse(
            "Sanitaer Mueller",
            "Austausch Mischbatterie 450,00",
            "SUMME 450,00",
        )
        assertNull(parsed.vatCents)
    }

    @Test
    fun `the month August is not read as a VAT line`() {
        val parsed = parse(
            "Gartenpflege Klein",
            "Leistungszeitraum August 320,00",
            "SUMME 320,00",
        )
        assertNull(parsed.vatCents)
    }

    @Test
    fun `a real UST line is still recognised`() {
        val parsed = parse(
            "Handwerk Nord",
            "Netto 500,00",
            "USt 19 % 95,00",
            "SUMME 595,00",
        )
        assertEquals(9_500L, parsed.vatCents)
    }

    @Test
    fun `MwSt with a space and a dot is still recognised`() {
        val parsed = parse(
            "Buero Sued",
            "Netto 100,00",
            "Mw. St. 19,00",
            "SUMME 119,00",
        )
        assertEquals(1_900L, parsed.vatCents)
    }
}
