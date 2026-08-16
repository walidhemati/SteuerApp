package de.hemati.steuerapp.tax

import de.hemati.steuerapp.data.db.MaritalStatus
import de.hemati.steuerapp.data.db.TaxProfileEntity
import de.hemati.steuerapp.data.db.TaxpayerType
import de.hemati.steuerapp.data.model.DeductionCategory
import de.hemati.steuerapp.ocr.ParsedReceipt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards against FALSE POSITIVES in the offline classifier: receipts that must never
 * be reported as deductible.
 *
 * Written deliberately from the outside — from concrete German receipt text and the
 * expected legal outcome — rather than from the classifier's internals, so it stays a
 * check on behaviour instead of a restatement of the implementation. A false positive
 * here would put a bogus Euro figure into the ELSTER hand-off PDF, which is the worst
 * failure this app can have.
 */
class FalsePositiveGuardTest {

    private val profile = TaxProfileEntity(
        steuerklasse = 1,
        taxpayerType = TaxpayerType.EMPLOYEE.name,
        maritalStatus = MaritalStatus.SINGLE.name,
        commuteOneWayKm = 25,
        commuteDaysPerYear = 220,
    )

    private fun v(text: String) =
        LocalClassifier.classify(text, ParsedReceipt(), profile, 2025)

    /** The critical finding: a bare payment-method line must not buy a §35a credit. */
    @Test
    fun `payment method alone is never deductible`() {
        val paymentOnly = listOf(
            "Zahlung per Überweisung",
            "IBAN DE02120300000000202051",
            "Kartenzahlung",
            "EC-Karte",
            "girocard",
            "PayPal",
            "Kreditkarte",
            "SEPA-Lastschrift",
            "Zahlbar innerhalb 14 Tagen",
            "bargeldlos",
            "Dauerauftrag",
            "BIC COBADEFFXXX",
        )
        for (t in paymentOnly) {
            val r = v(t)
            assertFalse("'$t' → ${r.category} deductible=${r.deductible}", r.deductible)
        }
    }

    /** Real invoices the reviewer turned into bogus §35a claims. */
    @Test
    fun `ordinary invoices are not craftsman services`() {
        val cases = listOf(
            "Stadtwerke Muenchen\nStromrechnung 2025\n812,40 EUR\nEinzug per SEPA-Lastschrift",
            "Telekom Deutschland GmbH\nMobilfunkrechnung\n49,95 EUR\nBankeinzug",
            "IKEA Deutschland\nMoebelkauf Regal BILLY\n640,00 EUR\nEC-Karte",
            "Autohaus Weber GmbH\nInspektion und Oelwechsel\n428,90 EUR\nKartenzahlung",
            "Steuerberater Dr. Klein\nHonorarrechnung\n350,00 EUR\nUeberweisung",
        )
        for (t in cases) {
            val r = v(t)
            assertFalse(
                "${t.lines()[0]} → ${r.category} ${r.citedParagraph} conf=${r.confidence}",
                r.deductible,
            )
        }
    }

    /** The major finding: a veto must not bury genuine business travel. */
    @Test
    fun `business travel fuel is deductible despite the fuel veto`() {
        val r = v(
            "Aral Tankstelle Berlin\nSuper E10 45,12 L\nGesamt 78,45 EUR\n" +
                "Dienstfahrt Kunde Muenchen, Reisekosten\nKartenzahlung",
        )
        assertEquals(DeductionCategory.WERBUNGSKOSTEN, r.category)
        assertTrue(r.deductible)
    }

    /** But a plain private fill-up must stay non-deductible. */
    @Test
    fun `private fuel stays non-deductible`() {
        val r = v("Aral Tankstelle Berlin\nSuper E10 45,12 L\nGesamt 78,45 EUR\nKartenzahlung")
        assertFalse("→ ${r.category} conf=${r.confidence}", r.deductible)
    }

    /** Supermarket receipts are the canonical false-positive risk. */
    @Test
    fun `supermarket and fast food are not deductible`() {
        val cases = listOf(
            "REWE Markt GmbH\nMilch 1,19\nBrot 2,49\nSUMME 12,847 EUR\nEC-Karte",
            "EDEKA\nGesamt 45,67 EUR\nMwSt 7%\nKartenzahlung",
            "ALDI SUED\nSUMME 23,45\nbar",
            "McDonald's Restaurant\nBig Mac Menu\n9,99 EUR",
            "dm-drogerie markt\nShampoo\n8,45 EUR\ngirocard",
        )
        for (t in cases) {
            val r = v(t)
            assertFalse("${t.lines()[0]} → ${r.category} conf=${r.confidence}", r.deductible)
        }
    }

    /** Cash payment is a statutory disqualifier for §35a and must be surfaced. */
    @Test
    fun `cash paid craftsman is capped and explains why`() {
        val r = v(
            "Malermeister Schmidt GmbH\nMalerarbeiten Wohnzimmer streichen\n" +
                "Arbeitslohn 800,00 EUR\nMaterial 200,00 EUR\nGesamt 1.000,00 EUR\nbar bezahlt",
        )
        assertTrue(
            "cash must cap confidence, got ${r.confidence}",
            r.confidence <= LocalClassifier.CASH_PAYMENT_CAP,
        )
        assertTrue(
            "reason must mention the cash problem: ${r.reason}",
            r.reason.contains("ar", ignoreCase = true),
        )
    }

    /** A properly documented, bank-paid craftsman invoice must classify. */
    @Test
    fun `bank paid craftsman with stated labour classifies under 35a Abs 3`() {
        val r = v(
            "Elektro Mueller GmbH\nElektroinstallation Renovierung Bad\n" +
                "Arbeitskosten 620,00 EUR\nMaterial 180,00 EUR\n" +
                "Gesamt 800,00 EUR\nZahlung per Ueberweisung",
        )
        assertEquals(DeductionCategory.HANDWERKERLEISTUNGEN, r.category)
        assertTrue(r.deductible)
    }

    /** The classifier must never throw or leave the confidence range. */
    @Test
    fun `never throws and confidence always in range`() {
        val inputs = listOf("", "   ", "\n\n\n", "€€€", "aaaaaaaa", "12345", "ÄÖÜß")
        for (t in inputs) {
            val r = v(t)
            assertTrue("conf ${r.confidence} for '$t'", r.confidence in 0.0..1.0)
        }
        val r = LocalClassifier.classify("REWE", ParsedReceipt(), null, 1999)
        assertTrue(r.confidence in 0.0..1.0)
    }
}
