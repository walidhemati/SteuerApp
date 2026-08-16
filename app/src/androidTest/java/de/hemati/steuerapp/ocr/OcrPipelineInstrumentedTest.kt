package de.hemati.steuerapp.ocr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import de.hemati.steuerapp.data.model.DeductionCategory
import de.hemati.steuerapp.tax.LocalClassifier
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The only tests in this project that exercise **real ML Kit output**.
 *
 * Every fixture in the JVM suite is typed text handed straight to the parser, which
 * means the whole OCR → parser → classifier seam was previously unexercised: the
 * parser was only ever tested against strings a human wrote, in the shape the parser
 * already expected. These tests close that gap by rendering a receipt to a bitmap and
 * putting it through [OcrService], so ML Kit really runs and really produces the text
 * the rest of the pipeline consumes.
 *
 * ## What this does NOT prove
 *
 * **A rendered bitmap is not a photograph.** Crisp, axis-aligned, evenly lit text is
 * the easiest possible input for an OCR engine. A real camera capture adds perspective
 * skew, motion blur, uneven lighting, shadow, paper curl, thermal-print fading and JPEG
 * artefacts, and it is exactly those that produce the scrambled line order, merged price
 * columns and `0`/`O`, `1`/`l` confusion the corpus does not handle.
 *
 * So: passing here proves the **wiring** works end to end with genuine ML Kit output.
 * It does not prove the pipeline is robust to a real photograph. That claim still
 * requires a physical device or a webcam passthrough (`-camera-back webcam0`), and
 * until then nothing may describe the OCR path as verified against real captures.
 *
 * Run with:
 * ```
 * ./gradlew :app:connectedDebugAndroidTest
 * ```
 */
@RunWith(AndroidJUnit4::class)
class OcrPipelineInstrumentedTest {

    private companion object {
        /**
         * Shared so two tests render the *same* bitmap. That matters: ML Kit's spatial
         * grouping depends on the layout, so a test pinning a grouping-dependent outcome
         * must use the identical input as the test that documents the grouping.
         */
        val CRAFTSMAN_INVOICE = listOf(
            "Musterfirma Sanitaer GmbH",
            "Handwerkerrechnung Nr. 2026-0042",
            "Rechnungsdatum: 14.03.2026",
            "",
            "Arbeitsleistung Badinstallation    480,00 EUR",
            "Materialkosten                     210,00 EUR",
            "",
            "Gesamtbetrag brutto                690,00 EUR",
            "enthaltene MwSt 19%                110,17 EUR",
            "",
            "Zahlbar per Ueberweisung",
        )
    }

    private lateinit var ocr: OcrService

    @Before
    fun setUp() {
        ocr = OcrService()
    }

    @After
    fun tearDown() {
        ocr.close()
    }

    // ---------------------------------------------------------------- rendering

    /**
     * Renders [lines] as black text on white, the way a flatbed scan of a receipt
     * would look. Deliberately generous: 34 px text on a 1000 px-wide canvas. The
     * point of these tests is the wiring, not OCR robustness — if the text were hard
     * to read, a failure would be ambiguous between "pipeline broken" and "OCR had a
     * bad day", and an ambiguous test is worse than no test.
     */
    private fun renderReceipt(lines: List<String>): Bitmap {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 34f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val lineHeight = 48
        val padding = 40
        val width = 1000
        val height = padding * 2 + lineHeight * lines.size

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(Color.WHITE)
            lines.forEachIndexed { i, line ->
                drawText(line, padding.toFloat(), (padding + lineHeight * (i + 1)).toFloat(), paint)
            }
        }
        return bitmap
    }

    private fun ocrOf(lines: List<String>): String = runBlocking {
        ocr.recognize(renderReceipt(lines)).also {
            Log.i("OcrPipelineTest", "--- ML Kit output ---\n$it\n---------------------")
        }
    }

    // ------------------------------------------------------------------- tests

    /**
     * Smoke test: ML Kit is actually present and returns something. If this fails,
     * every other failure in this class is a consequence and not a separate defect.
     */
    @Test
    fun mlKitRecognisesRenderedGermanText() {
        val text = ocrOf(listOf("Rechnung", "Gesamtbetrag brutto 690,00 EUR"))

        assertTrue("ML Kit returned nothing at all", text.isNotBlank())
        assertTrue(
            "Expected 'Rechnung' in ML Kit output, got:\n$text",
            text.contains("Rechnung", ignoreCase = true),
        )
    }

    /** German umlauts and ß survive the Latin recogniser — the corpus depends on it. */
    @Test
    fun mlKitPreservesUmlautsAndSharpS() {
        val text = ocrOf(listOf("Änderung Öffnung Übergabe Straße", "Grüße"))

        val hits = listOf("Änderung", "Öffnung", "Übergabe", "Straße")
            .count { text.contains(it, ignoreCase = true) }
        assertTrue(
            "Expected most umlaut words to survive OCR, only $hits/4 did. Output:\n$text",
            hits >= 3,
        )
    }

    /**
     * The whole point of this file: a craftsman invoice goes in as an IMAGE and comes
     * out the far end as a §35a verdict, with every stage running for real.
     */
    @Test
    fun craftsmanInvoiceSurvivesTheFullPipelineAsImage() {
        val ocrText = ocrOf(CRAFTSMAN_INVOICE)

        // Stage 2: the parser, on text it did not author.
        val parsed = ReceiptTextParser.parse(ocrText)
        Log.i("OcrPipelineTest", "parsed = $parsed")

        assertEquals("gross amount misread from real OCR", 69000L, parsed.grossCents)
        assertNotNull("no date parsed from real OCR text", parsed.dateIso)
        assertEquals("2026-03-14", parsed.dateIso)

        // Stage 3: the classifier, on parser output derived from real OCR.
        val verdict = LocalClassifier.classify(
            ocrText = ocrText,
            parsed = parsed,
            profile = null,
            taxYear = 2026,
        )
        Log.i("OcrPipelineTest", "verdict = $verdict")

        assertEquals(
            "expected a Handwerkerleistung verdict, got ${verdict.category} " +
                "(reason: ${verdict.reason})",
            DeductionCategory.HANDWERKERLEISTUNGEN,
            verdict.category,
        )
        assertTrue("expected the invoice to be deductible", verdict.deductible)
        assertTrue(
            "expected a §35a citation, got ${verdict.citedParagraph}",
            verdict.citedParagraph?.contains("35a") == true,
        )
    }

    /**
     * **Documents ACTUAL behaviour, and it is a defect.** Found by this test class on
     * its first run, 2026-08-16.
     *
     * ML Kit does not return a receipt line by line — it groups text spatially, and
     * **how it groups a two-column layout depends on the layout itself.** Both of these
     * were observed on clean rendered bitmaps, no photograph involved:
     *
     * ```
     * 11-line invoice          ->  all labels first, then all amounts:
     *                              "Arbeitsleistung Badinstallation"
     *                              "Materialkosten" ... then "480,00 EUR" "210,00 EUR" ...
     *
     * 5-line invoice           ->  first row keeps its amount, the rest do not:
     *                              "Arbeitsleistung Badinstallation 480,00 EUR"
     *                              "Materialkosten" "Gesamtbetrag brutto"
     *                              "210,00 EUR" "690,00 EUR"
     * ```
     *
     * That inconsistency is the point. `ReceiptTextParser` looks for an amount on, or
     * just after, a label's line — an assumption that holds for typed fixtures and only
     * sometimes for real ML Kit output. When it does not hold:
     *
     * - **`labourCostCents` comes back null** even though the invoice states the
     *   Arbeitskosten plainly. `RulesEngine.eligibleBaseCents()` falls back to the
     *   gross, so §35a is computed on €690 instead of €480 — a **44 % overstatement** —
     *   with `taxCreditsAssumeFullInvoiceIsLabour` raised.
     * - **`vatCents` comes back null** for the same reason.
     *
     * The safety design holds: the parser stays silent rather than guessing, and the
     * overstatement is flagged rather than hidden. But the exact-labour path that
     * invariant 4a describes may fire far less often on real input than the JVM suite
     * suggests — and a photograph will be worse than either case above.
     *
     * The fix is probably to stop discarding geometry: ML Kit exposes per-block bounding
     * boxes, and `OcrService` currently returns only `visionText.text`. Reuniting a label
     * with the amount on its baseline would make this robust.
     *
     * This test pins the broken behaviour on the layout that reproducibly separates.
     * **When someone fixes the parser, this test fails — editing it is the fix, not a
     * weakening.**
     */
    @Test
    fun mlKitDetachesAmountsFromLabels_soLabourCostIsLost() {
        // Deliberately the same layout as craftsmanInvoiceSurvivesTheFullPipelineAsImage,
        // which is the one observed to separate labels from amounts completely.
        val ocrText = ocrOf(CRAFTSMAN_INVOICE)
        val parsed = ReceiptTextParser.parse(ocrText)
        Log.i("OcrPipelineTest", "detachment check, parsed = $parsed")

        // Documents ACTUAL behaviour: the stated Arbeitskosten are lost, because
        // "480,00 EUR" no longer sits with "Arbeitsleistung".
        assertEquals(
            "labourCostCents is null today because ML Kit detaches the amount from its " +
                "label on this layout. If it now parses, the defect is fixed — update " +
                "this test and CLAUDE.md's Known gaps. OCR output was:\n$ocrText",
            null,
            parsed.labourCostCents,
        )

        // The gross still parses: it is recovered without needing its label.
        assertEquals(69000L, parsed.grossCents)
    }

    /**
     * The false-positive guard, run against real OCR rather than typed text. A
     * supermarket receipt reported as deductible puts a bogus euro figure into the PDF
     * the user hands the Finanzamt, so this direction matters more than a miss.
     */
    @Test
    fun supermarketReceiptIsNotDeductibleFromRealOcr() {
        val ocrText = ocrOf(
            listOf(
                "REWE Markt GmbH",
                "Filiale 4711",
                "Datum: 03.04.2026",
                "",
                "Vollmilch 3,5%            1,29 EUR",
                "Brot                      2,49 EUR",
                "Kaffee                    6,99 EUR",
                "",
                "SUMME                    10,77 EUR",
                "EC-Karte",
            ),
        )

        val parsed = ReceiptTextParser.parse(ocrText)
        val verdict = LocalClassifier.classify(
            ocrText = ocrText,
            parsed = parsed,
            profile = null,
            taxYear = 2026,
        )
        Log.i("OcrPipelineTest", "supermarket verdict = $verdict")

        assertTrue(
            "A supermarket receipt was reported deductible as ${verdict.category} — " +
                "this is the failure mode that puts a bogus figure in front of the " +
                "Finanzamt. Reason: ${verdict.reason}",
            !verdict.deductible,
        )
    }
}
